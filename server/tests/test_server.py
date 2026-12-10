import os
import socket
import struct
import subprocess
import sys
import time

import numpy as np
import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
SERVER = os.path.join(HERE, "..", "voxshift_server.py")
MAGIC = 0x56585331


@pytest.fixture(scope="module")
def port():
    p = subprocess.Popen([sys.executable, SERVER, "--converter", "pitch", "--port", "0"],
                         stdout=subprocess.PIPE, text=True)
    line = p.stdout.readline().strip()
    assert line.startswith("LISTENING "), line
    yield int(line.split()[1])
    p.terminate()
    p.wait(timeout=5)


def connect(port, rate=16000, ch=1):
    s = socket.create_connection(("127.0.0.1", port), timeout=5)
    pkg = b"test.client"
    s.sendall(struct.pack(">IH", MAGIC, len(pkg)) + pkg + struct.pack(">IBB", rate, ch, 0))
    return s


def read_exact(s, n):
    buf = b""
    while len(buf) < n:
        chunk = s.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("closed")
        buf += chunk
    return buf


def read_reply(s):
    magic, status = struct.unpack(">IBxxx", read_exact(s, 8))
    assert magic == MAGIC
    return status


def send_audio(s, seq, x):
    pcm = np.clip(np.rint(x * 32768), -32768, 32767).astype("<i2").tobytes()
    s.sendall(struct.pack(">BII", 1, seq, len(pcm)) + pcm)
    t, rseq, ln = struct.unpack(">BII", read_exact(s, 9))
    assert t == 1 and rseq == seq and ln == len(pcm)
    return np.frombuffer(read_exact(s, ln), dtype="<i2").astype(np.float32) / 32768


def run_tone(s, hz, seconds=2, rate=16000, block=640):
    t = np.arange(rate * seconds) / rate
    x = (0.5 * np.sin(2 * np.pi * hz * t)).astype(np.float32)
    out = []
    for i in range(0, len(x) - block + 1, block):
        out.append(send_audio(s, i // block, x[i:i + block]))
    return np.concatenate(out)


def freq(y, rate=16000):
    y = y[rate // 2:]
    pos = np.where((y[:-1] < 0) & (y[1:] >= 0))[0]
    return (len(pos) - 1) * rate / (pos[-1] - pos[0])


def test_handshake_and_same_length_reply(port):
    s = connect(port)
    assert read_reply(s) == 0
    y = send_audio(s, 0, np.zeros(333, dtype=np.float32))
    assert len(y) == 333
    s.close()


def test_pitch_converter_shifts_and_control_frames_work(port):
    s = connect(port)
    assert read_reply(s) == 0
    ctrl = b"pitch=-5.0\n"
    s.sendall(struct.pack(">BII", 2, 0, len(ctrl)) + ctrl)
    y = run_tone(s, 200)
    want = 200 * 2 ** (-5 / 12)
    assert abs(freq(y) - want) < want * 0.03
    s.close()


def test_stereo_is_refused(port):
    s = connect(port, ch=2)
    assert read_reply(s) == 1
    s.close()


def test_bad_magic_closes_connection(port):
    s = socket.create_connection(("127.0.0.1", port), timeout=5)
    s.sendall(b"\x00" * 16)
    assert s.recv(16) == b""
    s.close()
