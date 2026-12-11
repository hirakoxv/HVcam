# HVcam

Virtual camera app that replaces the camera feed of a target app
(e.g. a chat/video-call app) with a looping local video (`virtual.mp4`).

**Developed by hirakox.**

## Two engines

Pick the engine at the top of the Target section in HVcam. Both use the
same target picker, video picker and resolution settings.

### Root engine (LSPosed)

For rooted devices. HVcam is an LSPosed module; picking a target in
HVcam writes the module enable flag + scope rows directly into
LSPosed's `modules_config.db` via `su` (no manual ticking in LSPosed
Manager needed; if root is denied, use the *Open LSPosed* button).
The module itself is the Java hook in `HookMain.java`.

### No-root engine (Shizuku + Frida)

For devices without root, if the Shizuku app/server is running
(Android 11+ can start Shizuku via wireless debugging):

1. HVcam asks for the Shizuku permission once.
2. **Start injection** stages `frida-inject` + `hvcam.js` through
   `DCIM/Camera1/frida/` and a watcher script in `/data/local/tmp/hvcam/`
   via `Shizuku.newProcess`.
3. The watcher attaches `frida-inject` to the target process; the script
   hooks Camera2/Camera1 APIs, plays/decodes `virtual.mp4` into the real
   surfaces and spoofs the configured resolution.

Caveats for the Shizuku engine: it depends on what the Shizuku server
user (shell by default, root if Shizuku was started with root) is
allowed to ptrace under SELinux on your ROM; hardened apps may also
detect Frida. Logs: `/data/local/tmp/hvcam/inject.log`.

## Usage

1. Install the APK. Grant storage access (on Android 11+ HVcam asks for
   *All files access* to write `DCIM/Camera1/`; root mode can also work
   via the root-granted folder).
2. Choose the engine (Root · LSPosed / No root · Shizuku).
3. Pick the **target app** (or leave *All apps*). Picking a target
   applies it in the chosen engine automatically (root approval prompt
   for the LSPosed engine; Shizuku permission for the other).
4. Pick a **video** — it is copied to `DCIM/Camera1/virtual.mp4`
   automatically and its native resolution is adopted.
5. Optionally adjust the **resolution** preset/custom size and toggles.
6. Open the target app and start a video call / open the camera. The
   status line in HVcam (“Last injected into …”) confirms injection.

## Building

```bash
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Requirements: JDK 17, Android SDK platform 34 (compileSdk) +
build-tools 34.0.0. The `frida-inject` binary is **not** committed; CI
downloads frida-inject 17.31.1 (android-arm64) into
`app/src/main/assets/frida/` and bundles `hvcam-entry.js` with
`frida-java-bridge` (via esbuild) into `hvcam.js` before building (see
`.github/workflows/android.yml`). For a local build, place a
`frida-inject` arm64 binary at that path and bundle the entry script
the same way.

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
