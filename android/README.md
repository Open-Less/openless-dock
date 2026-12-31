# OpenLess Dock for Android (`android/`)

Native **Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService`** floating touch dock for Android phones and tablets, built with 1:1 `schemaVersion = 4` configuration parity with Windows OpenLess Dock and zero modifications required inside core OpenLess.

## Live Captures (Android 14 · API 34 · 420dpi)

### Brand Logo Parity, Desktop-Matched Icons, Orientations, Sizes & Real Official OpenLess Interop (Latest)

| Brand Logo & App Drawer (Side-by-Side with OpenLess) | Settings Header Brand Mark & Official OpenLess Detection | Flush `24×56dp` Mic Bezel Ear (`0px`) |
| :---: | :---: | :---: |
| ![Android 14 App Drawer Official OpenLess and OpenLess Dock Icons](../docs/assets/android-v2-new-logo-drawer.png) | ![Android 14 Settings with New Brand Mark & Desktop Icons](../docs/assets/android-v2-new-logo-settings.png) | ![Android 14 Desktop-Matched Mic Bezel Ear](../docs/assets/android-v2-collapsed-ear.png) |

| Horizontal Pill Over Official OpenLess | Horizontal Large (`48dp`) & Live Controls | Official OpenLess Live Recording Interop | Official OpenLess Processing Wave Dots |
| :---: | :---: | :---: | :---: |
| ![Android 14 Horizontal Stadium Pill over Official OpenLess](../docs/assets/android-v2-horizontal-dock.png) | ![Android 14 Horizontal Large Size & Orientation Controls](../docs/assets/android-v2-horizontal-large.png) | ![Android 14 Real Official OpenLess Live Recording Interop](../docs/assets/android-v2-openless-interop-recording.png) | ![Android 14 Real Official OpenLess Processing Wave Dots](../docs/assets/android-v2-openless-interop-processing.png) |

### Earlier Milestone Captures (Preserved)

| Live Sandbox & Floating Dock | Collapsed Edge Ear | 简体中文设置页 (`zh-CN`) | English Settings (`EN`) |
| :---: | :---: | :---: | :---: |
| ![Android 14 Live Sandbox with expanded OpenLess Dock](../docs/assets/android-sandbox-live.png) | ![Android 14 collapsed 24x56dp flush right-edge ear](../docs/assets/android-collapsed-ear.png) | ![Android 14 Simplified Chinese Settings](../docs/assets/android-settings-zh-CN.png) | ![Android 14 English Settings](../docs/assets/android-settings-en.png) |

## Architecture (Route A: Standalone Companion + OpenLess Intent Bridge)

- **Non-Activating Floating Canvas (`DockOverlayService.kt` + `DockGlyphs.kt`)**:
  - Uses `WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY` with `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` so tapping any key on the dock **never steals input focus** or dismisses the active text field.
  - 1:1 visual parity with Windows OpenLess Dock: concentric stadium pill (`outerR = btn/2 + pad`, `#F216181E` + 1dp hairline), circular action buttons, hairline divider, vertical/horizontal orientations (`vertical` / `horizontal` with auto-rotated `···`/`⋮` handle), 3 live size presets (`compact 36dp` / `medium 42dp` / `large 48dp`), pulsing stop square while recording, 3 animated amber wave dots while processing, angled pencil Voice Polish glyph, and flush `24×56dp` D-shaped bezel ear with cobalt status bar and microphone icon.
  - Enforces `VoiceTouchPolicy`: in **Hold to Talk (`hold`)** mode, the Voice button never drags (0 ms press-to-start, `<180 ms` stray-tap cancel, `180–380 ms` short-utterance guard); in **Tap Toggle (`toggle`)** mode, every button remains draggable with magnetic edge snap, bezel-push collapse, 4s adaptive idle dim, and `onConfigurationChanged` portrait ↔ landscape re-anchoring.
- **Zero-Focus-Steal Input, Soft-Keyboard Suppression & Visibility Bridge (`DockAccessibilityService.kt`)**:
  - Tracks live editable input focus across apps to power **`Text Input` (`displayMode = "auto"`)** visibility (auto-hides on launcher or read-only views, reappears immediately when an editable text box gains focus).
  - Optional **Hide Soft Keyboard (`suppressSoftKeyboard`)** toggle in Settings: uses `AccessibilityService.SoftKeyboardController` (`SHOW_MODE_HIDDEN`) so tapping an input box while the dock is expanded does not pop up the system typing keyboard; collapsing to the edge ear, disabling, or stopping the dock immediately restores `SHOW_MODE_AUTO`.
  - Executes Unicode-safe (including CJK & emoji surrogate pairs) **Backspace** (tap + hold-repeat), **Enter** (`ACTION_IME_ENTER` on single-line inputs / `\n` on multi-line inputs), **Undo** (per-context text snapshot stack, or cancels active dictation), and **Voice Polish**.
- **Dual-Mode OpenLess Android Integration (`OpenLessAndroidBridge.kt`)**:
  - **Signed Companion Bridge (`SignedBridge`)**: Guarded by the signature-level permission `com.openless.dock.permission.DOCK_BRIDGE` + API 34+ kernel `sentFromUid`/`sentFromPackage` + `PackageManager.checkSignatures` so unrelated third-party apps cannot spoof dictation state or mutate dock settings.
  - **Zero-Modification Official OpenLess Interop (`OfficialInterop`)**: Verified live against unmodified official `OpenLess_2.0.5-Beta.1_x86_64.apk` (`com.openless.app`). Automatically detects official OpenLess, triggers its live overlay bubble (`contentDescription == "OpenLess"`) or `OpenLessImeService` voice/cancel controls via `DockAccessibilityService` `ACTION_CLICK` without modifying the official APK or relaxing signature broadcast checks, and mirrors live Recording / Processing / Idle state.
  - **Standalone Mode (`Standalone`)**: Works completely standalone even when OpenLess is not installed (Backspace / Enter / Undo / Live Sandbox / bilingual UI).
  - Outgoing signed-bridge broadcasts to `com.openless.app` (carrying monotonic `sessionId`):
    - `com.openless.app.action.DOCK_TOGGLE_DICTATION`
    - `com.openless.app.action.DOCK_START_DICTATION`
    - `com.openless.app.action.DOCK_STOP_DICTATION`
    - `com.openless.app.action.DOCK_CANCEL_DICTATION`
    - `com.openless.app.action.DOCK_VOICE_POLISH`
  - Incoming signed-bridge dictation state broadcast (`com.openless.dock.action.OPENLESS_STATE_CHANGED`, extras `state` = `"idle" | "recording" | "processing"` and **required** monotonic `sessionId > 0` echoing the originating command's `sessionId` or strictly increasing for companion-initiated sessions; unversioned `sessionId == 0` broadcasts are rejected while a versioned session is active).
  - Debug CLI commands (`com.openless.dock.action.COMMAND`) are strictly `BuildConfig.DEBUG`-only and signature-permission guarded (`ori_v`, `ori_h`, `size_compact`, `size_medium`, `size_large`, `reset_pos`, etc.).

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
adb shell am broadcast -n com.openless.dock/.bridge.DockDebugCommandReceiver \
  -a com.openless.dock.action.COMMAND --es cmd "collapse"
```

> `DockDebugCommandReceiver` is merged only into debug builds (`src/debug/AndroidManifest.xml`) and guarded by `android.permission.DUMP` + API 34+ `sentFromUid` (`SHELL_UID`/`ROOT_UID`/`myUid`), while `DockCommandReceiver` remains strictly gated by the signature-level `com.openless.dock.permission.DOCK_BRIDGE` permission for same-key companion broadcasts.

Supported commands: `show`, `hide`, `toggle`, `collapse`, `expand`, `mode_hold`, `mode_toggle`, `display_auto`, `display_always`, `lang_en`, `lang_zh`, `enable_all_buttons`.

## Companion OpenLess Android Bridge (~30 lines)

To connect OpenLess Android (`com.openless.app`) to OpenLess Dock without coupling UI layers, register a lightweight `BroadcastReceiver` in OpenLess Android listening to the 5 `com.openless.app.action.DOCK_*` ordered broadcasts (setting `resultCode = Activity.RESULT_OK` to acknowledge delivery) and forwarding them to `OpenLessRuntimeService`, while emitting `com.openless.dock.action.OPENLESS_STATE_CHANGED` with `state` and required monotonic `sessionId > 0` whenever dictation transitions between `idle`, `recording`, and `processing`.

## License

GNU Affero General Public License v3.0 ([LICENSE](../LICENSE)).
