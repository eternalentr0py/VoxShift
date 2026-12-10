# VoxShift wire protocol v1

One TCP (or local-socket) connection per audio stream. Header fields are big-endian; audio is
signed 16-bit little-endian PCM, interleaved when there is more than one channel.

## Handshake (client → server)

| Field | Size | Description |
|-------|------|-------------|
| magic | 4 | `VOX1` |
| version | 2 | 1 |
| sample_rate | 4 | e.g. 16000 |
| channels | 2 | usually 1 |
| frame_samples | 4 | samples per frame the client will send |

Server replies with the same header (echo) or closes.

## Stream

Client and server then exchange frames:

| Field | Size | Description |
|-------|------|-------------|
| seq | 4 | monotonically increasing |
| samples | 4 | number of samples in this frame |
| pcm | samples * channels * 2 | little-endian s16 |

Either side may close the connection to end the stream. Partial frames are not sent.
