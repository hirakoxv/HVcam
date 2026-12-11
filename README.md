# HVcam

A modernized fork of [android_virtual_cam](https://github.com/w2016561536/android_virtual_cam)
by w2016561536 — an LSPosed/Xposed module that replaces the camera feed of a
target app with a looping local video (`virtual.mp4`).

**Developed by hirakox** (fork/maintenance), based on the upstream project by
w2016561536.

## What's new in HVcam

- **Rebrand** — app name, launcher icon, log tag and package
  (`com.hirakox.hvcam`) updated; English UI throughout.
- **Target app picker** — choose the app that receives the virtual feed
  (e.g. WhatsApp) from an in-app searchable list, or leave it on
  *All apps*. Stored in the configuration; the hook skips other packages
  before installing anything.
- **Video picker** — pick any video from the system file picker. HVcam
  copies it to `DCIM/Camera1/virtual.mp4` for you and automatically reads
  the video's native resolution. No more manual copying with a file manager.
- **Resolution setting** — presets (480p–4K) or a custom width × height.
  The hook spoofs this size in:
  - Camera1: `Camera.Parameters.getPreviewSizeList()` / `getPreviewSize()`
  - Camera2: `StreamConfigurationMap.getOutputSizes()`

  (Previously you had to edit/resize the video to match a toast message.)
- **Toggles instead of marker files** — module on/off, video audio, toast
  messages, permission-warning and private-folder behaviour are switches in
  the UI. For compatibility the legacy marker files are still kept in sync:
  `disable.jpg`, `no_toast.jpg`, `no-silent.jpg`, `force_show.jpg`,
  `private_dir.jpg` in `DCIM/Camera1/`, and manually created markers are
  honoured by the hook.
- **Clean Material 3 UI** — single settings screen (Java + XML with
  Material Components), day/night themes, no ads/trackers.

## How configuration reaches the hook

Settings are saved by the HVcam UI to all of:

1. `SharedPreferences` (`hvcam_config`) — read by the hook via
   `XSharedPreferences` under LSPosed;
2. `DCIM/Camera1/hvcam_config.properties` — shared file the hook reads
   when `XSharedPreferences` is unavailable;
3. the legacy marker files listed above.

The hook re-checks file modification times on every camera call, so toggles
take effect for new camera sessions without restarting the target app
(the app may still need a restart if it already opened the camera).

## Usage

1. Install the APK, enable the module in LSPosed and select its scope
   (at least the target app). Restart the target app.

   > **LSPosed (the engine) is still required, but you no longer have to
   > configure it by hand.** Android's sandbox never runs this module's code
   > inside another app unless LSPosed loads it there. However, when you
   > pick a target inside HVcam (or tap *Apply scope via root*), HVcam asks
   > for root once (`su`, approved in your root manager) and writes the
   > module enable flag + scope rows directly into LSPosed's
   > `modules_config.db` — replacing the manual ticking in LSPosed Manager.
   > If root is denied, use the **Open LSPosed** button and tick manually
   > (recommended-scope apps are also pre-declared). The status line under
   > the header shows the last app the hook was actually injected into —
   > if it stays at "Not injected into any app yet", the scope (or the
   > module toggle) in LSPosed is not active for the target app yet.
   > Force-stop the target app after changing scope (HVcam does this
   > automatically for a specific target when applying via root).

2. Open HVcam and grant storage access (on Android 11+ HVcam asks for
   *All files access*, which this kind of module needs to write to
   `DCIM/Camera1/`).
3. Pick the **target app** (or leave *All apps* — recommended, and let
   LSPosed scope alone decide).
4. Pick a **video** — it is copied automatically and its resolution is
   adopted as the configured resolution.
5. Optionally adjust the **resolution** preset/custom size and the toggles.
6. Open the target app and start a video call / open the camera.

### Notes

- The configured resolution should match your video as closely as possible,
  especially for apps using the legacy Camera1 preview-callback API.
- If a target app has no storage permission, HVcam falls back to that app's
  private `Android/data/<pkg>/files/Camera1/` folder (see the
  *Use private video folder* toggle) — most modern apps (Camera2) can read
  the shared `DCIM/Camera1/virtual.mp4` through the granted all-files
  access instead.
- Changing the applicationId (`com.example.vcam` → `com.hirakox.hvcam`)
  means this is a new install: remove the old module, enable HVcam in
  LSPosed and re-select the scope.

## Building

```bash
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Requirements: JDK 17, Android SDK platform 34 (compileSdk) + build-tools 34.0.0.

### GitHub Actions

Pushing to `main`/`master` (or opening a PR, or running the workflow
manually from the Actions tab) builds the debug APK automatically —
see `.github/workflows/android.yml`. Download it from the workflow run's
`HVcam-Debug-APK` artifact.

## Credits

- Upstream project: [android_virtual_cam](https://github.com/w2016561536/android_virtual_cam)
  by w2016561536.
- HVcam fork, redesign and maintenance: **hirakox**.

## Disclaimer

For lawful testing with videos and apps you have the right to use. You are
solely responsible for how you use this module and for complying with the
terms of service of any app you use it with.
