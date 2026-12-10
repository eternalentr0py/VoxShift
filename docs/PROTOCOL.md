# VoxShift wire protocol v1

One TCP (or local-socket) connection per audio stream. Header fields are big-endian; audio is
signed 16-bit little-endian PCM, interleaved when there is more than one channel.

```
client -> server   Hello:  u32 magic 0x56585331 ("VXS1"), u16 len, utf8 package name,
                           u32 sample rate, u8 channels, u8 reserved
server -> client   Reply:  u32 magic, u8 status (0 ok, 1 refused), 3 reserved bytes

then repeatedly:
client -> server   Frame:  u8 type, u32 seq, u32 length, payload
server -> client   Frame:  same layout
```

| type | name    | direction        | payload                                               |
|------|---------|------------------|-------------------------------------------------------|
| 1    | AUDIO   | both             | PCM. The server answers each AUDIO frame with an AUDIO frame of the same `seq` and the same length. |
| 2    | CONTROL | client -> server | UTF-8 lines `key=value`, e.g. `pitch=-5.0`. No reply. |
| 3    | BYE     | server -> client | empty. The server is stopping on purpose; stop sending audio. |

Rules: maximum payload 1 MiB. A client must not send a second AUDIO frame before it has the reply
to the first. Servers may add latency by answering with silence at the start of a stream, but must
always return exactly as many samples as they received.

Two uses:

* hooked app -> VoxShift app (loopback `127.0.0.1:47123` or abstract socket `voxshift.bridge`),
  any sample rate, 1-8 channels
* VoxShift app -> cloud server (`server/voxshift_server.py`), 16 kHz mono
