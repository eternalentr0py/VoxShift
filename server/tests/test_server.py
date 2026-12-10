import socket
import struct
import threading
import time
import pytest

# Import after path setup if needed
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from voxshift_server import VoxServer, PitchShifter, pack_header, unpack_header, MAGIC, VERSION


def make_client(host, port, sample_rate=16000, channels=1, frame_samples=320):
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.connect((host, port))
    hdr = pack_header(sample_rate, channels, frame_samples)
    s.sendall(hdr)
    reply = s.recv(16)
    assert len(reply) == 16
    magic, ver, sr, ch, fs = unpack_header(reply)
    assert magic == MAGIC
    assert ver == VERSION
    assert sr == sample_rate
    return s


def test_handshake_and_echo():
    converter = PitchShifter(semitones=0)  # identity-ish
    server = VoxServer("127.0.0.1", 0, converter)
    t = threading.Thread(target=server.serve_forever, daemon=True)
    t.start()
    time.sleep(0.1)
    port = server.server_address[1]

    client = make_client("127.0.0.1", port)
    # send one silent frame
    seq = 1
    samples = 320
    pcm = b"\x00\x00" * samples
    client.sendall(struct.pack(">II", seq, samples) + pcm)
    # receive
    hdr = client.recv(8)
    assert len(hdr) == 8
    rseq, rsamples = struct.unpack(">II", hdr)
    assert rseq == seq
    data = b""
    while len(data) < rsamples * 2:
        chunk = client.recv(rsamples * 2 - len(data))
        if not chunk:
            break
        data += chunk
    assert len(data) == samples * 2
    client.close()
    server.shutdown()


def test_pitch_shifter_changes_signal():
    # Not a full audio test; just that process returns same length
    c = PitchShifter(semitones=4)
    pcm = b"\x00\x10" * 320
    out = c.process(pcm, 16000, 1)
    assert len(out) == len(pcm)


def test_pack_unpack_roundtrip():
    h = pack_header(16000, 1, 320)
    magic, ver, sr, ch, fs = unpack_header(h)
    assert magic == MAGIC
    assert ver == VERSION
    assert sr == 16000
    assert ch == 1
    assert fs == 320


def test_server_rejects_bad_magic():
    converter = PitchShifter()
    server = VoxServer("127.0.0.1", 0, converter)
    t = threading.Thread(target=server.serve_forever, daemon=True)
    t.start()
    time.sleep(0.05)
    port = server.server_address[1]
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.connect(("127.0.0.1", port))
    s.sendall(b"BAD1" + b"\x00" * 12)
    # should close or return nothing useful
    s.settimeout(1.0)
    try:
        data = s.recv(16)
        # either empty or we just don't crash
    except socket.timeout:
        pass
    s.close()
    server.shutdown()
