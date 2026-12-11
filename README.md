# HVcam

Virtual camera app for rooted devices: it replaces the camera feed of a
target app (e.g. a chat/video-call app) with a looping local video
(`virtual.mp4`).

**Developed by hirakox.**

## How it works (root + Frida, no framework modules)

HVcam is a plain APK. Grant it superuser once and it does everything else:

1. It ships `frida-inject` (downloaded from the Frida project at build
   time) plus its own injection script (`assets/frida/hvcam.js`).
2. Tapping **Start root mode** copies those files to `/data/adb/hvcam/`
   via `su` and launches a small root watcher script there.
3. The watcher waits for the target app process, attaches
   `frida-inject` with the HVcam script, and records the injection in
   `DCIM/Camera1/hvcam_status.properties` (shown in the HVcam status line).
4. Inside the target app the script hooks Camera2 (and the legacy
   Camera1 APIs): session outputs are redirected to a virtual surface,
   the video is played into the real preview surfaces with `MediaPlayer`,
   and frames are decoded into `ImageReader` surfaces with `MediaCodec`.
   The configured resolution (preset or custom) is offered first in
   `getPreviewSizeList()` / `getOutputSizes()`.

No module framework has to be installed or configured. Selecting a target
app inside HVcam (or leaving *All apps*, which injects into the
recommended chat/call apps) automatically (re)starts root mode for it.
**Stop** in the app kills the watcher and the injector.

Requirements & caveats:

- A rooted device with `su` available to HVcam (Magisk / KernelSU /
  APatch). Approve the superuser prompt for HVcam once.
- arm64 device (the bundled `frida-inject` is the android-arm64 build).
- Frida injection can be detected by hardened apps; if the target app
  refuses to run with an injector attached, root mode will not work for
  that app. Logs are at `/data/adb/hvcam/inject.log` (root readable).
- The video should match the configured resolution as closely as
  possible, especially for apps using the legacy Camera1 API.

## Usage

1. Install the APK, open HVcam and grant storage access (on Android 11+
   HVcam asks for *All files access*, needed to write `DCIM/Camera1/`).
2. Pick the **target app** (or leave *All apps*). Picking a target starts
   root mode automatically — approve the superuser prompt.
3. Pick a **video** — it is copied to `DCIM/Camera1/virtual.mp4`
   automatically and its native resolution is adopted as the configured
   resolution.
4. Optionally adjust the **resolution** preset/custom size and toggles
   (module on/off, video audio, toast messages in the old Java sense are
   kept via the shared config; the injection script reads
   `DCIM/Camera1/hvcam_config.properties`).
5. Open the target app and start a video call / open the camera. The
   status line in HVcam (“Last injected into …”) confirms the injection.

## Building

```bash
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Requirements: JDK 17, Android SDK platform 34 (compileSdk) +
build-tools 34.0.0. The `frida-inject` binary is **not** committed to the
repo; CI downloads frida-inject 16.7.19 (android-arm64) into
`app/src/main/assets/frida/` before building — see
`.github/workflows/android.yml`. For a local build, place a
`frida-inject` arm64 binary at that path yourself.

### GitHub Actions

Pushing to `main`/`master` (or opening a PR, or running the workflow
manually from the Actions tab) builds the debug APK automatically.
Download it from the workflow run's `HVcam-Debug-APK` artifact.

## Credits

- Upstream project: [android_virtual_cam](https://github.com/w2016561536/android_virtual_cam)
  by w2016561536.
- HVcam fork, redesign and maintenance: **hirakox**.

## Disclaimer

For lawful testing with videos and apps you have the right to use. You are
solely responsible for how you use this module and for complying with the
terms of service of any app you use it with.
