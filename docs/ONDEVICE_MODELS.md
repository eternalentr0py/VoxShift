# On-device models

VoxShift ships no voice models. The "On-device AI" engine runs any ONNX model that follows this
contract, described by a small JSON file. You pick both files in the app; they are copied into the
app's private storage.

## Contract

* one waveform-to-waveform streaming model, causal, fixed chunk size
* input `audio`: float32, shape `[1, chunk]`, mono, at `sample_rate`
* output: float32, same number of samples
* optional recurrent state: each state tensor is an extra input whose value is the matching extra
  output of the previous call (zeros on the first call)
* optional scalar input `[1]` that receives the pitch setting in semitones

## Config file

```json
{
  "sample_rate": 16000,
  "chunk": 640,
  "input": "audio",
  "output": "audio_out",
  "pitch_input": "pitch",
  "states": [ { "in": "state_in", "out": "state_out", "shape": [1, 8] } ]
}
```

`input`, `output`, `pitch_input` and `states` are optional. Defaults: `audio` / `audio`.

## Check the path first

`python tools/make_test_model.py` writes `test_gain.onnx` and `test_gain.json`, a toy model that
halves the volume and passes a state through. If you hear the volume drop, file picking, ONNX
Runtime, state feedback and the pitch input all work.

## Honest limits

* Most popular voice conversion systems (RVC and similar) are not a single streaming ONNX graph:
  they combine a content encoder, a pitch extractor and a generator, and need context windows.
  They need an adapter that exports them to this contract, or you run them in the cloud server.
* Phone CPUs struggle with large models. If you hear dropouts, raise the buffer on the Voice tab,
  or move the model to the cloud server.
* I have not tested any real voice model against this engine.
