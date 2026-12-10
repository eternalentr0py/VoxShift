#!/usr/bin/env python3
"""VoxShift cloud server.

Speaks the VoxShift wire protocol v1 (docs/PROTOCOL.md): the phone app sends mono int16 audio
blocks, the server runs them through a converter and returns a block of the same length.

Run:
    python voxshift_server.py --converter passthrough
    python voxshift_server.py --converter pitch            # numpy test converter, not AI
    python voxshift_server.py --converter my_model:MyConverter   # your own AI model, see below

Plugging in an AI model: write a module exposing a Converter subclass (see `Converter` and
`WindowedConverter`) and pass --converter module:ClassName. Put the module next to this file or
on PYTHONPATH. VoxShift does not ship any voice models.
"""
import argparse
import asyncio
import importlib
import ssl
import struct
import sys

import numpy as np

MAGIC = 0x56585331
TYPE_AUDIO = 1
TYPE_CONTROL = 2
STATUS_OK = 0
STATUS_REFUSED = 1
MAX_PAYLOAD = 1 << 20


# --------------------------------------------------------------------------- converters

class Converter:
    """Base class. One instance is created per client connection."""

    def __init__(self, rate: int, **opts):
        self.rate = rate
        self.params = {}

    def set_param(self, key: str, value: float) -> None:
        self.params[key] = value

    def convert(self, x: np.ndarray) -> np.ndarray:
        """x: float32 mono in [-1, 1]. Return float32 audio of the same length."""
        raise NotImplementedError


class PassthroughConverter(Converter):
    def convert(self, x):
        return x


class PitchConverter(Converter):
    """Two-tap granular pitch shifter (a test converter, not AI). Same algorithm as the app's
    built-in test shifter."""

    def __init__(self, rate, **opts):
        super().__init__(rate)
        self.win = int(rate * 0.060)
        self.hist = np.zeros(self.win + 16, dtype=np.float32)
        self.phase = 0.0
        self.ratio = 1.0

    def set_param(self, key, value):
        super().set_param(key, value)
        if key == "pitch":
            self.ratio = 2.0 ** (value / 12.0)

    def convert(self, x):
        n = len(x)
        H = len(self.hist)
        buf = np.concatenate([self.hist, x]).astype(np.float64)
        inc = (1.0 - self.ratio) / self.win
        ph = self.phase + inc * np.arange(1, n + 1)
        y = np.zeros(n)
        idx = H + np.arange(n)
        for tap in (0, 1):
            p = (ph + 0.5 * tap) % 1.0
            delay = p * self.win + 2.0
            g = 0.5 - 0.5 * np.cos(2.0 * np.pi * p)
            rp = idx - delay
            i0 = np.floor(rp).astype(np.int64)
            fr = rp - i0
            y += g * (buf[i0] * (1.0 - fr) + buf[i0 + 1] * fr)
        self.phase = float(ph[-1] % 1.0)
        self.hist = buf[-H:].astype(np.float32)
        return y.astype(np.float32)


class WindowedConverter(Converter):
    """Helper for models that need left context (HuBERT/ContentVec style).

    Subclass and implement `model(window) -> audio` returning an array of the same length as
    `window`. The converter keeps the last `context_ms` of input, feeds context + new block to the
    model and returns only the part that corresponds to the new block.
    """

    context_ms = 400

    def __init__(self, rate, **opts):
        super().__init__(rate)
        self.ctx = int(rate * self.context_ms / 1000)
        self.hist = np.zeros(0, dtype=np.float32)

    def model(self, window: np.ndarray) -> np.ndarray:
        raise NotImplementedError

    def convert(self, x):
        window = np.concatenate([self.hist, x])
        y = self.model(window)
        if len(y) != len(window):
            raise ValueError("model() must return the same number of samples it was given")
        self.hist = window[-self.ctx:] if self.ctx > 0 else window[:0]
        return y[-len(x):]


BUILTIN = {"passthrough": PassthroughConverter, "pitch": PitchConverter}


def load_converter_class(spec: str):
    if spec in BUILTIN:
        return BUILTIN[spec]
    if ":" not in spec:
        raise SystemExit(f"unknown converter '{spec}' (built-ins: {', '.join(BUILTIN)}; or module:Class)")
    mod_name, cls_name = spec.split(":", 1)
    mod = importlib.import_module(mod_name)
    return getattr(mod, cls_name)


# --------------------------------------------------------------------------- protocol

def pcm_to_float(b: bytes) -> np.ndarray:
    return np.frombuffer(b, dtype="<i2").astype(np.float32) / 32768.0


def float_to_pcm(x: np.ndarray, n: int) -> bytes:
    if len(x) < n:
        x = np.concatenate([x, np.zeros(n - len(x), dtype=np.float32)])
    x = np.clip(np.rint(x[:n] * 32768.0), -32768, 32767).astype("<i2")
    return x.tobytes()


async def read_hello(reader):
    magic, = struct.unpack(">I", await reader.readexactly(4))
    if magic != MAGIC:
        raise ValueError("bad magic")
    n, = struct.unpack(">H", await reader.readexactly(2))
    pkg = (await reader.readexactly(n)).decode("utf-8", "replace")
    rate, ch, _ = struct.unpack(">IBB", await reader.readexactly(6))
    if not 8000 <= rate <= 192000 or not 1 <= ch <= 8:
        raise ValueError("unsupported format")
    return pkg, rate, ch


def reply(status: int) -> bytes:
    return struct.pack(">IBBBB", MAGIC, status, 0, 0, 0)


def parse_control(payload: bytes):
    for line in payload.decode("utf-8", "replace").splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            try:
                yield k.strip(), float(v)
            except ValueError:
                pass


class Server:
    def __init__(self, converter_cls, max_clients: int, verbose: bool):
        self.converter_cls = converter_cls
        self.max_clients = max_clients
        self.verbose = verbose
        self.clients = 0

    async def handle(self, reader, writer):
        peer = writer.get_extra_info("peername")
        try:
            pkg, rate, ch = await read_hello(reader)
            if self.clients >= self.max_clients:
                writer.write(reply(STATUS_REFUSED))
                await writer.drain()
                return
            if ch != 1:
                writer.write(reply(STATUS_REFUSED))
                await writer.drain()
                return
            self.clients += 1
            try:
                conv = self.converter_cls(rate)
                writer.write(reply(STATUS_OK))
                await writer.drain()
                if self.verbose:
                    print(f"[{peer}] {pkg} {rate} Hz connected", flush=True)
                loop = asyncio.get_running_loop()
                while True:
                    hdr = await reader.readexactly(9)
                    ftype, seq, ln = struct.unpack(">BII", hdr)
                    if ln > MAX_PAYLOAD:
                        raise ValueError("payload too large")
                    payload = await reader.readexactly(ln)
                    if ftype == TYPE_CONTROL:
                        for k, v in parse_control(payload):
                            conv.set_param(k, v)
                        continue
                    if ftype != TYPE_AUDIO:
                        continue
                    x = pcm_to_float(payload)
                    y = await loop.run_in_executor(None, conv.convert, x)
                    out = float_to_pcm(np.asarray(y, dtype=np.float32), len(x))
                    writer.write(struct.pack(">BII", TYPE_AUDIO, seq, len(out)) + out)
                    await writer.drain()
            finally:
                self.clients -= 1
        except (asyncio.IncompleteReadError, ConnectionError, ValueError):
            pass
        finally:
            if self.verbose:
                print(f"[{peer}] closed", flush=True)
            try:
                writer.close()
            except Exception:
                pass


async def serve(args):
    srv = Server(load_converter_class(args.converter), args.max_clients, args.verbose)
    ctx = None
    if args.tls_cert:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(args.tls_cert, args.tls_key)
    server = await asyncio.start_server(srv.handle, args.host, args.port, ssl=ctx)
    port = server.sockets[0].getsockname()[1]
    print(f"LISTENING {port}", flush=True)
    async with server:
        await server.serve_forever()


def main(argv=None):
    ap = argparse.ArgumentParser(description="VoxShift cloud server")
    ap.add_argument("--converter", default="passthrough",
                    help="passthrough | pitch | module:ClassName")
    ap.add_argument("--host", default="127.0.0.1",
                    help="bind address (use 0.0.0.0 for LAN/VPN; there is no authentication)")
    ap.add_argument("--port", type=int, default=47200)
    ap.add_argument("--max-clients", type=int, default=2)
    ap.add_argument("--tls-cert")
    ap.add_argument("--tls-key")
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args(argv)
    sys.path.insert(0, ".")
    try:
        asyncio.run(serve(args))
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
