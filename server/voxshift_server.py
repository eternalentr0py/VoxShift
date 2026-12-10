#!/usr/bin/env python3
"""VoxShift cloud server - wire protocol + converter plug-in."""

from __future__ import annotations

import argparse
import importlib
import socket
import socketserver
import struct
import sys
from typing import Protocol

MAGIC = b"VOX1"
VERSION = 1
HEADER_SIZE = 16  # magic(4) + version(2) + sample_rate(4) + channels(2) + frame_samples(4)


def pack_header(sample_rate: int, channels: int, frame_samples: int) -> bytes:
    return struct.pack(">4sH I H I", MAGIC, VERSION, sample_rate, channels, frame_samples)


def unpack_header(data: bytes):
    magic, ver, sr, ch, fs = struct.unpack(">4sH I H I", data)
    return magic, ver, sr, ch, fs


class Converter(Protocol):
    def process(self, pcm: bytes, sample_rate: int, channels: int) -> bytes:
        """pcm is s16le interleaved. Return same (or similar) length s16le."""
        ...


class PitchShifter:
    """Simple test converter: pitch shift via naive resampling (not high quality)."""

    def __init__(self, semitones: float = 4.0):
        self.ratio = 2 ** (semitones / 12.0)

    def process(self, pcm: bytes, sample_rate: int, channels: int) -> bytes:
        import array

        if channels != 1:
            # only mono for this toy
            return pcm
        samples = array.array("h")
        samples.frombytes(pcm)
        n = len(samples)
        if n == 0:
            return pcm
        out_n = n
        out = array.array("h", [0] * out_n)
        for i in range(out_n):
            src = i * self.ratio
            i0 = int(src)
            if i0 >= n - 1:
                out[i] = samples[n - 1]
            else:
                frac = src - i0
                out[i] = int(samples[i0] * (1 - frac) + samples[i0 + 1] * frac)
        return out.tobytes()


class VoxServer(socketserver.ThreadingTCPServer):
    allow_reuse_address = True

    def __init__(self, host: str, port: int, converter: Converter):
        self.converter = converter
        super().__init__((host, port), VoxHandler)


class VoxHandler(socketserver.BaseRequestHandler):
    def handle(self):
        sock: socket.socket = self.request
        sock.settimeout(30.0)
        try:
            hdr = self._recv_exact(HEADER_SIZE)
            if not hdr:
                return
            magic, ver, sample_rate, channels, frame_samples = unpack_header(hdr)
            if magic != MAGIC or ver != VERSION:
                return
            # echo handshake
            sock.sendall(pack_header(sample_rate, channels, frame_samples))

            while True:
                meta = self._recv_exact(8)
                if not meta:
                    break
                seq, samples = struct.unpack(">II", meta)
                nbytes = samples * channels * 2
                pcm = self._recv_exact(nbytes)
                if pcm is None or len(pcm) != nbytes:
                    break
                out = self.server.converter.process(pcm, sample_rate, channels)
                # keep original sample count for simplicity
                out_samples = len(out) // (channels * 2)
                sock.sendall(struct.pack(">II", seq, out_samples) + out)
        except (ConnectionResetError, BrokenPipeError, socket.timeout, struct.error):
            pass
        finally:
            try:
                sock.close()
            except Exception:
                pass

    def _recv_exact(self, n: int) -> bytes | None:
        buf = b""
        while len(buf) < n:
            chunk = self.request.recv(n - len(buf))
            if not chunk:
                return None if not buf else buf
            buf += chunk
        return buf


def load_converter(spec: str) -> Converter:
    if ":" not in spec:
        raise SystemExit("converter must be module.path:ClassName")
    mod_name, cls_name = spec.rsplit(":", 1)
    mod = importlib.import_module(mod_name)
    cls = getattr(mod, cls_name)
    return cls()


def main():
    ap = argparse.ArgumentParser(description="VoxShift cloud server")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument(
        "--converter",
        default=None,
        help="module:Class implementing process(pcm, sr, ch) -> bytes",
    )
    ap.add_argument("--semitones", type=float, default=4.0, help="for built-in PitchShifter")
    args = ap.parse_args()

    if args.converter:
        converter = load_converter(args.converter)
    else:
        converter = PitchShifter(semitones=args.semitones)

    server = VoxServer(args.host, args.port, converter)
    print(f"VoxShift server on {args.host}:{args.port}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nshutting down")
        server.shutdown()


if __name__ == "__main__":
    main()
