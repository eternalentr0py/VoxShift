# On-device AI (RVC)

VoxShift converts your voice on the phone with the RVC pipeline, using three ONNX files that you
provide and pick in the app (they are copied into the app's private storage):

| File | What it is | Contract |
|---|---|---|
| Voice model | your trained RVC voice, exported to ONNX | inputs `feats` (f32 or f16, `[1,T,C]`), `p_len` (int64 `[1]`), `sid` (int64 `[1]`), and for pitch models `pitch` (int64 `[1,T]`) and `pitchf` (f32 `[1,T]`); one audio output. Must carry the JSON metadata (key `metadata`: `samplingRate`, `f0`, `embChannels`, `embedder`, `embOutputLayer`, `useFinalProj`) |
| HuBERT / ContentVec | speech content features | input: 16 kHz audio `[1,N]`; outputs named `unit12` (768-d), `units9` (256-d) or `unit12s`. The app picks the one the voice model asks for |
| RMVPE | pitch tracker | inputs `waveform` `[1,N]` and `threshold` `[1]`; output f0 in Hz at 100 frames/s |

The exact shapes follow the ONNX export of **w-okada's voice-changer** ("export to ONNX" for the
voice model; its `content_vec_500.onnx` and `rmvpe.onnx` for the other two). Voice models
exported that way, and the same helper models, are what other open-source mobile RVC apps use too.
I could not verify download links from the build environment, so find them yourself and check the
licence of every model you use.

## Using it

1. Choose the three files in the **On-device AI** card, pick it as the engine.
2. Tap **Benchmark**. It times one streaming step per accelerator with your models and selects the
   fastest one that keeps up with real time.
3. Pick a preset: *Fast* (160 ms blocks, least delay, roughest), *Balanced*, *Quality*.
4. Use "Hear myself" with headphones to try it before enabling apps in LSPosed.

## Common mistakes

* A `.index` file (FAISS retrieval index) or `.pth` checkpoint is not a model VoxShift can load. The app rejects them. You need `.onnx` files.
* RMVPE and HuBERT are shared helper models, not part of your trained voice.

## What to expect

* Delay is roughly `(buffer blocks + 1) x block + look-ahead`, shown under the presets.
  Expect 0.4-0.8 s. That is inherent to RVC, not a bug.
* The phone must finish each block in less than the block's length. If it cannot, you get dropouts
  (counted as underruns in Activity) and the audio is silence, not your real voice, unless you
  turned on "Send my real voice if conversion fails".
* CPU is the safe choice. XNNPACK can speed up fp32 models. NNAPI often falls back to the CPU for
  these dynamic-shape networks and can even be slower; the benchmark tells you. Smaller (fp16 or
  quantised) exports and lower-quality presets are the main levers if it is too slow.
* Loading three networks takes several seconds and a few hundred MB of RAM. Until it finishes,
  apps hear silence.

## Not verified

The streaming logic is unit-tested against stand-in networks with the real tensor shapes. The
ONNX Runtime adapter (`OrtRvcModels`) has not been run against real models: the build environment had no
Android SDK and no model files. If a model fails to load, the message in the app names which file and why;
paste it back.
