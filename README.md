# VoxShift

AI voice changing for a phone with **temporary root**. VoxShift never writes to the system: no
remounts, no `/system` or `/vendor` changes, no boot-image edits, no SELinux or verity changes. The
hook lives in memory inside the apps you choose and disappears when you reboot.

```
 app you picked in LSPosed                       VoxShift app (this repo)                  optional
┌──────────────────────────────┐   loopback    ┌──────────────────────────────┐   TCP   ┌────────────────┐
│ AudioRecord.read() hook      │ ───────────►  │ bridge → pipeline → engine   │ ──────► │ server/*.py    │
│ (MicHook, runs in the app)   │ ◄───────────  │  Cloud AI | On-device | Test │ ◄────── │ your AI model  │
└──────────────────────────────┘ converted PCM └──────────────────────────────┘         └────────────────┘
```

## What it is, honestly

| Part | Status |
|---|---|
| Audio core (resampling, framing, async engines, wire protocol) | Written in plain Java, **unit-tested** (12 tests), including a Java client talking to the real Python server |
| Python server + converter plug-in interface | **Tested** (4 tests) |
| Android app, UI, LSPosed hook, ONNX engine | **Written but never compiled or run** - there was no Android SDK where this was produced. Expect to fix a few compile errors on the first CI run; paste the log back and they are quick to fix |
| Voice models | **Not included.** Real AI conversion needs a model you provide (see below) |

The built-in "Test shifter" is a plain pitch shifter, not AI. It is there so you can prove the whole
path works (app → hook → bridge → your ears) before spending time on a model.

## Engines

* **Cloud AI** - the app streams 16 kHz audio to `server/voxshift_server.py` on a PC or server,
  where you plug in the model (RVC-style, anything that turns audio into audio). Best quality, and
  the realistic way to get real AI voices. See `server/README.md`.
* **On-device AI** - runs a streaming ONNX model on the phone. You must supply a model that matches
  the contract in `docs/ONDEVICE_MODELS.md`. Most popular voice-conversion systems do not export to
  that shape directly, so treat this as a framework, not a ready-made feature.
* **Test shifter** - built in, not AI.

## Build with GitHub Actions

1. Create a repo, copy this folder's contents into it, push to `main`.
2. The **Build** workflow runs the tests and builds the APK. Download `VoxShift-apk` from the run.
3. Optional: add secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` so every
   build is signed with the same key and installs over the previous one.

Local build: `./gradlew :app:assembleDebug` (JDK 17 and the Android SDK).

## Use it

1. Install the APK, get your temporary root, load Zygisk Next + LSPosed.
2. LSPosed → Modules → **VoxShift** on → tick the apps whose voice should change.
3. Open VoxShift → Voice tab → pick an engine → press the power button.

## Layout

```
core/         pure Java: wire protocol, resampler, pipeline, engines (tested)
xposed-stub/  compile-only stubs of the Xposed API (LSPosed provides the real one at runtime)
app/          Compose UI, foreground service, bridge server, root diagnostics, LSPosed hook
server/       Python cloud server (tested) and converter plug-in interface
tools/        make_test_model.py - toy ONNX model to check the on-device path
docs/         PROTOCOL.md, ONDEVICE_MODELS.md
```
