# VoxShift cloud server

Minimal TCP server that speaks the VoxShift wire protocol and hands each frame to a converter
plug-in. Drop in any model that turns PCM into PCM.

## Run

```bash
pip install -r requirements.txt
python voxshift_server.py --host 0.0.0.0 --port 8765
```

Point the VoxShift app (Cloud AI engine) at this host:port on your LAN or via a tunnel.

## Converter interface

Implement a class with:

```python
def process(self, pcm: bytes, sample_rate: int, channels: int) -> bytes:
    """pcm is s16le. Return same length (or close) s16le."""
    ...
```

and pass an instance via `--converter path.to.module:ClassName` or use the built-in
`PitchShifter` for testing.

See `voxshift_server.py` for the full contract and the test converter.
