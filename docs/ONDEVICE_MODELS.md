# On-device models

VoxShift ships no voice models. The "On-device AI" engine runs any ONNX model that follows this
contract, described by a small JSON file. You pick both files in the app; they are copied into the
app's private storage.

## Contract

The model must:

* Accept a single input tensor named `input` of shape `[1, N]` (or `[N]`) float32, where N is a
  fixed frame size in samples at 16 kHz.
* Produce a single output tensor named `output` of the same shape and type.
* Be a pure feed-forward conversion: same length in, same length out, no state across frames
  (or the state must be internal and the model must tolerate independent frames).

Optional metadata in the JSON sidecar:

```json
{
  "sample_rate": 16000,
  "frame_samples": 320,
  "input_name": "input",
  "output_name": "output",
  "notes": "optional free text"
}
```

If the JSON is missing, the engine assumes 16 kHz and tries common input/output names.

## Making a test model

```bash
python tools/make_test_model.py -o test.onnx
```

That writes a tiny identity (or mild pitch) model you can use to verify the on-device path end-to-end
without a real voice-conversion network.

## Real models

Most public RVC / So-VITS / etc. checkpoints are not streaming ONNX with this exact I/O shape.
You will need to export or re-wrap your model (or run conversion on a server and use the Cloud AI
engine instead).
