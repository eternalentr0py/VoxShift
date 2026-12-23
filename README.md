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
| Audio core (resampling, framing, async engines, wire protocol) | Written in plain Java, **unit-tested** (18 tests, including the streaming RVC engine against stand-in models), including a Java client talking to the real Python server |
| Python server + converter plug-in interface | **Tested** (4 tests) |
| Android app, UI, LSPosed hook, ONNX Runtime adapter for RVC | **Written but never compiled or run** - there was no Android SDK where this was produced. Expect to fix a few compile errors on the first CI run; paste the log back and they are quick to fix |
| Voice models | **Not included.** On-device AI needs three .onnx files you provide (see `docs/ONDEVICE_MODELS.md`). The real models have **never been run through this code** - only stand-ins were - so the first real test on your phone is the true test |

The built-in "Test shifter" is a plain pitch shifter, not AI. It is there so you can prove the whole
path works (app → hook → bridge → your ears) before spending time on a model.

## Engines

* **On-device AI** (main mode) - runs RVC voice conversion entirely on the phone: ContentVec/HuBERT +
  RMVPE pitch + your RVC voice model, via ONNX Runtime, streamed in short blocks with a crossfade.
  No PC, no network. You provide the three .onnx files (`docs/ONDEVICE_MODELS.md`). Quality/speed
  presets and a CPU / XNNPACK / NNAPI choice with a built-in benchmark let you find what your phone
  can run in real time. GPU/NPU is not automatically faster for these networks, so it is measured, not assumed.
* **Cloud AI** - optional upgrade: stream to `server/voxshift_server.py` on a PC if you ever want
  heavier models. See `server/README.md`.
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
4. Force-stop the ticked app and reopen it. When it records, it appears on the Activity tab.
5. **Hear myself** on the Voice tab tests an engine without any hook (headphones!).

## Limits you should know about

* **Only Java `AudioRecord` capture is hooked.** Apps that capture through native AAudio/OpenSL ES
  (many games, some call apps) or `MediaRecorder` are not affected. "Works in every app" is not true
  of this version. A native hook would be a separate, riskier project.
* **Latency.** Expect roughly 100-400 ms depending on engine and buffer setting. AI engines need it.
* **If VoxShift is not running, ticked apps use your real microphone.** If it is running but the
  engine fails, apps hear silence unless you turn on "Send my real voice if conversion fails".
* The hook reaches VoxShift over loopback TCP (the target app needs the INTERNET permission) or an abstract
  local socket (some Android versions block that between apps). If an app never shows up on the Activity tab,
  load the hook log there: it says why the connection failed.
* The loopback port has no authentication, so another app on the phone could connect to it. It can
  only get its own audio echoed back, but be aware of it.
* Root and injection are visible to apps that look for them. Banking apps and competitive games may
  refuse to run or ban the account. Only tick apps you are willing to test with.
* Your microphone audio leaves the phone when you use Cloud AI. Run the server yourself, on a
  network you trust, and use TLS or a VPN across anything else.
* Use it for your own voice. Do not use it to impersonate other people.

## Layout

```
core/         pure Java: wire protocol, resampler, pipeline, engines (tested)
xposed-stub/  compile-only stubs of the Xposed API (LSPosed provides the real one at runtime)
app/          Compose UI, foreground service, bridge server, root diagnostics, LSPosed hook
server/       Python cloud server (tested) and converter plug-in interface
docs/         PROTOCOL.md, ONDEVICE_MODELS.md
```
