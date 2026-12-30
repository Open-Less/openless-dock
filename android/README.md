# OpenLess Dock for Android (`android/`)

Native **Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService`** floating touch dock for Android phones and tablets, built with 1:1 `schemaVersion = 4` configuration parity with Windows OpenLess Dock and zero modifications required inside core OpenLess.

## Live Captures (Android 14 · API 34 · 420dpi)

| Live Sandbox & Expanded Floating Dock | Flush `24×56dp` Screen-Edge Ear (`0px`) |
| :---: | :---: |
| ![Android 14 Live Sandbox with expanded OpenLess Dock](../docs/assets/android-sandbox-live.png) | ![Android 14 collapsed 24x56dp flush right-edge ear](../docs/assets/android-collapsed-ear.png) |

| 简体中文设置页 (`zh-CN`) | English Settings (`EN`) |
| :---: | :---: |
| ![Android 14 Simplified Chinese Settings](../docs/assets/android-settings-zh-CN.png) | ![Android 14 English Settings](../docs/assets/android-settings-en.png) |

## Architecture (Route A: Standalone Companion + OpenLess Intent Bridge)

- **Non-Activating Floating Canvas (`DockOverlayService.kt`)**:
  - Uses `WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY` with `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` so tapping any key on the dock **never steals input focus** or dismisses the active text field.
  - Hardware-accelerated Canvas rendering of the shadowless matte-graphite capsule (`#F216181E` + 1dp hairline) and the flush `24×56dp` D-shaped screen-edge ear (`0px` against left/right bezel).
  - Enforces `VoiceTouchPolicy`: in **Hold to Talk (`hold`)** mode, the Voice button never drags (0 ms press-to-start, `<180 ms` stray-tap cancel, `180–380 ms` short-utterance guard); in **Tap Toggle (`toggle`)** mode, every button remains draggable with magnetic edge snap, bezel-push collapse, 4s adaptive idle dim, and `onConfigurationChanged` portrait ↔ landscape re-anchoring.
- **Zero-Focus-Steal Input & Visibility Bridge (`DockAccessibilityService.kt`)**:
  - Tracks live editable input focus across apps to power **`Text Input` (`displayMode = "auto"`)** visibility (auto-hides on launcher or read-only views, reappears immediately when an editable text box gains focus).
  - Executes Unicode-safe (including CJK & emoji surrogate pairs) **Backspace** (tap + hold-repeat), **Enter** (`ACTION_IME_ENTER` on single-line inputs / `\n` on multi-line inputs), **Undo** (per-context text snapshot stack, or cancels active dictation), and **Voice Polish**.
- **OpenLess Android Companion Intent Contract (`OpenLessAndroidBridge.kt`)**:
  - Guarded by the signature-level permission `com.openless.dock.permission.DOCK_BRIDGE` so unrelated third-party apps cannot spoof dictation state or mutate dock settings.
  - Outgoing broadcasts to `com.openless.app` (carrying monotonic `sessionId`):
    - `com.openless.app.action.DOCK_TOGGLE_DICTATION`
    - `com.openless.app.action.DOCK_START_DICTATION`
    - `com.openless.app.action.DOCK_STOP_DICTATION`
    - `com.openless.app.action.DOCK_CANCEL_DICTATION`
    - `com.openless.app.action.DOCK_VOICE_POLISH`
  - Incoming dictation state broadcast (`com.openless.dock.action.OPENLESS_STATE_CHANGED`, extras `state` = `"idle" | "recording" | "processing"` and optional `sessionId`).
  - Debug CLI commands (`com.openless.dock.action.COMMAND`) are strictly `BuildConfig.DEBUG`-only and signature-permission guarded.
  - Works completely standalone even when OpenLess is not installed (Backspace / Enter / Undo / Live Sandbox / bilingual UI).

## Build & Unit Tests

Requirements: JDK 17 or 21, Android SDK (`compileSdk = 34`, `build-tools;34.0.0`).

```bash
export ANDROID_HOME=/config/android-sdk
cd android

# Run full JVM unit test suite (DockConfig, DockStrings, VoiceTouchPolicy, TextEditLogic, DeepSeekPolishClient)
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug
```

## Live Emulator Verification (Android 14 KVM)

```bash
export ANDROID_HOME=/config/android-sdk
export ANDROID_USER_HOME=/config/.android
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"

# Launch Android 14 x86_64 KVM emulator
emulator -avd openless_api34 -no-audio -gpu swiftshader_indirect -no-boot-anim -no-snapshot &
adb wait-for-device

# Install & grant Overlay + Accessibility permissions
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set com.openless.dock SYSTEM_ALERT_WINDOW allow
adb shell settings put secure enabled_accessibility_services com.openless.dock/com.openless.dock.platform.DockAccessibilityService
adb shell settings put secure accessibility_enabled 1

# Launch Settings or Live Sandbox
adb shell am start -n com.openless.dock/.ui.MainActivity --es tab sandbox
```

### Debug Broadcast Control (`adb` CLI Parity)

```bash
adb shell am broadcast -n com.openless.dock/.bridge.DockCommandReceiver \
  -a com.openless.dock.action.COMMAND --es cmd "collapse"
```

Supported commands: `show`, `hide`, `toggle`, `collapse`, `expand`, `mode_hold`, `mode_toggle`, `display_auto`, `display_always`, `lang_en`, `lang_zh`, `enable_all_buttons`.

## Companion OpenLess Android Bridge (~30 lines)

To connect OpenLess Android (`com.openless.app`) to OpenLess Dock without coupling UI layers, register a lightweight `BroadcastReceiver` in OpenLess Android listening to the 5 `com.openless.app.action.DOCK_*` actions above and forwarding them to `OpenLessRuntimeService`, while emitting `com.openless.dock.action.OPENLESS_STATE_CHANGED` whenever dictation transitions between `idle`, `recording`, and `processing`.

## License

GNU Affero General Public License v3.0 ([LICENSE](../LICENSE)).
