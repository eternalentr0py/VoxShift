# VoxShift server

```
pip install -r requirements.txt
python voxshift_server.py --converter pitch          # numpy test converter (not AI)
python voxshift_server.py --converter my_model:MyConverter --host 0.0.0.0
```

Then in the app: Voice tab -> Cloud AI -> server address and port (default 47200) -> Test connection.

There is no authentication. Keep it on `127.0.0.1` (with `adb reverse tcp:47200 tcp:47200`), your
home network, or a VPN. Use `--tls-cert` and `--tls-key` and the TLS switch if it crosses a network
you do not trust. Your microphone audio goes to this server.

## Plugging in a voice model

Create `my_model.py` next to `voxshift_server.py`:

```python
import numpy as np
from voxshift_server import WindowedConverter

class MyConverter(WindowedConverter):
    context_ms = 500                    # how much past audio the model wants

    def __init__(self, rate, **opts):
        super().__init__(rate)
        self.net = load_your_model()    # once per connection

    def model(self, window: np.ndarray) -> np.ndarray:
        # window: float32 mono at the connection's rate (16 kHz), context + new audio
        # return float32 audio of exactly the same length
        return self.net.convert(window, pitch=self.params.get("pitch", 0.0))
```

`set_param("pitch", ...)` is called when the slider moves. VoxShift does not ship or endorse any
particular model. Only convert voices you have the right to use.
