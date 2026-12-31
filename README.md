# OpenLess Dock

**English** · [简体中文](README.zh-CN.md) · [Android](android/README.md) · [Spec](docs/SPEC.md) · [macOS Plan](macos/README.md) · [Contributing](CONTRIBUTING.md)

Dictate, delete a typo, or press Enter on a Windows tablet, 2-in-1, or handheld PC without opening the touch keyboard. **OpenLess Dock** is a separate floating toolbar for [OpenLess](https://github.com/Open-Less/openless). OpenLess records, transcribes, and inserts your speech. Dock puts the controls at the edge of the screen.

[Quick start](#quick-start) · [Buttons](#voice-trigger-modes--action-buttons) · [FAQ](#faq) · [Uninstall](#uninstall) · [OpenLess user guide](https://github.com/Open-Less/openless/blob/beta/USAGE.md)

## Quick start

Dock is available for **Windows 10 / 11** and **Android 8+ (API 26+, [`android/`](android/README.md))**. See the [platform roadmap](#platform-roadmap) for macOS and Linux.

### 1. Set up OpenLess

[Download OpenLess for Windows](https://github.com/Open-Less/openless/releases/latest) and follow the [first-time setup guide](https://github.com/Open-Less/openless/blob/beta/USAGE.md#first-time-setup) to grant microphone access and configure speech recognition. Leave OpenLess running. Skip this step if dictation already works or you only need Backspace and Enter.

### 2. Install Dock

Choose **Code → Download ZIP** in this repository. Extract the archive and open PowerShell in the folder containing both `install.ps1` and the `windows` folder. If you use Git, you can get the source with these commands instead.

```powershell
git clone https://github.com/Open-Less/openless-dock.git
Set-Location openless-dock
```

With either method, run the following command from the repository root. The script builds Dock with Windows’ built-in `csc.exe`, starts it, and creates shortcuts for startup at sign-in and **OpenLess Dock Settings** on your desktop.

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

### 3. Try dictation in Notepad

1. Open Notepad and tap a blank line to place the cursor.
2. Tap the microphone on the right edge of the screen, say “Meet at ten tomorrow,” then tap again to stop. Wait for the text to appear at the cursor.
3. Tap **Backspace** to delete the last character and **Enter** to start a new line. In a chat app, Enter may send the message.

Prefer push-to-talk? Tap `···` and choose **Voice Trigger → Hold to Talk**. Hold the microphone while speaking and release to transcribe. In this mode, drag `···` to move the dock.

The native Windows toolbar keeps the cursor in your app as you tap or drag. Tap the chevron to collapse the dock to the screen edge, then tap the tab to expand it. Select **Text Input** in Settings to show the dock only when it detects a text field.

![OpenLess Dock live on a Windows 11 26H2 tablet desktop (right-edge dock + optional bottom toggle pill)](docs/assets/desktop-win11.png)

---

## Voice Trigger Modes & Action Buttons

### Voice Trigger Modes (Live-Switchable in Settings)

| Mode | Trigger Behavior | Drag Behavior | Best For |
| --- | --- | --- | --- |
| **Tap Toggle (Default)** | Tap once to start, tap again to stop & transcribe | Voice and all other keys support drag-to-move | Long hands-free dictation |
| **Hold to Talk** | Press Voice to start recording; release to transcribe (`<180 ms` stray taps auto-cancel) | Voice is dedicated to hold-to-talk (never drags); drag Backspace / Enter / `···` handle to move | Fast chat replies |

### Dock Action Buttons (Toggle Individually in Settings)

| Button | Default | Behavior & Live Visual Feedback |
| --- | --- | --- |
| **Voice Dictation** | On | Cobalt blue (idle) → pulsing rose red (recording) → amber wave dots (processing) → blue on insert |
| **Backspace** | On | Tap deletes 1 char; press & hold (420 ms delay, 70 ms repeat) deletes continuously |
| **Enter** | On | Injects `Return` directly into the active input (submit or newline) |
| **Undo** | Optional | Cancels active dictation while recording, or sends `Ctrl+Z` when idle |
| **Voice Polish** | Optional | Fires OpenLess's selection-voice hotkey for AI text rewriting |
| **Collapse (`›`/`‹`)** | Auto | Tucks into a flush `24×56dp` screen-edge ear (or push past bezel); tap ear once to expand |
| **Settings (`···`)** | On | Opens the live bilingual Settings panel |

---

## Live Three-State Capture (Windows 11 · 200% DPI)

![OpenLess Dock expanded, 4s idle-dim, and flush screen-edge ear states](docs/assets/dock-states-en.png)

---

## Dual-Platform Brand Identity & Live Bilingual Settings (`EN` / `简体中文`)

Both Windows (`.ico` exe, taskbar, system tray, Settings header) and Android (adaptive launcher icon, monochrome status-bar icon, Settings header) share one unified OpenLess-family brand mark — an open graphite precision ring paired with the vertical matte-graphite mini-dock capsule and cobalt voice orb:

| Unified Brand Mark (`256px` → `16px`) | Windows 10 Live Settings & Titlebar Icon | Android 14 App Drawer (Side-by-Side with OpenLess) |
| :---: | :---: | :---: |
| ![OpenLess Dock Brand Mark](docs/assets/openless-dock-logo-preview.png) | ![OpenLess Dock Windows 10 New Brand Logo Settings](docs/assets/win10-new-logo-settings.png) | ![Android 14 App Drawer Official OpenLess and OpenLess Dock Icons](docs/assets/android-v2-new-logo-drawer.png) |

Button toggles, orientation, size preset, visibility mode, voice trigger mode, opacity, edge snap, idle dim, taskbar toggle, and UI language all **apply live with zero restart**:

| English (`EN`) | 简体中文 (`Auto` / `中文`) |
| :---: | :---: |
| ![OpenLess Dock English Settings UI](docs/assets/settings-en.png) | ![OpenLess Dock Simplified Chinese Settings UI](docs/assets/settings-zh-CN.png) |

---

## System Tray & Bottom Taskbar Pill (Toggleable On / Off)

By default, OpenLess Dock anchors cleanly to the **system tray**, and the **bottom taskbar pill starts OFF** — turn it on or off anytime:

- **3 ways to toggle the bottom taskbar pill On / Off**:
  1. **Tray / dock right-click menu**: check or uncheck **Taskbar Toggle Pill (Touch)**;
  2. **Settings panel**: toggle **Taskbar Toggle** live (runs zero background timers when off);
  3. [CLI commands](#configuration--cli-verbs) include `--toggle-pill`, `--show-pill`, and `--hide-pill`.
- **Direct system tray control**: left-click toggles dock visibility; double-click opens Settings (tablet users can drag the OpenLess Dock brand icon out of the `^` overflow tray onto the visible taskbar).

![OpenLess Dock Windows 11 optional bottom taskbar toggle pill active vs hidden](docs/assets/taskbar-toggle-en.png)

- **Cobalt + solid dot** = visible; **muted slate + hollow ring** = hidden. Tap without stealing focus, drag horizontally to position, right-click for Settings.
- On Windows 10, automatically detects `ReBarWindow32` & `TrayNotifyWnd` bounds to sit cleanly left of News & Interests and the `^` tray chevron.

---

## Verified on Windows 10 (Build 19045 · 100% DPI)

![OpenLess Dock verified live on Windows 10: dock, 0px edge ear, context menu, and smart taskbar pill](docs/assets/win10-showcase-en.png)

---

## Android Companion (`android/` · Verified Live with Official OpenLess on Android 14 API 34)

Native **Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService`** companion sharing the exact `schemaVersion = 4` config contract, desktop-matched concentric stadium pill & circular icons, live **Vertical / Horizontal** orientation and **Compact / Medium / Large** sizing, flush `24×56dp` mic bezel ear, Hold-to-Talk zero-drag policy, `"Text Input"` auto-visibility, and **dual-mode OpenLess Android integration** (verified live with unmodified official `OpenLess_2.0.5-Beta.1` + signature-authenticated Route A Intent bridge; see [`android/README.md`](android/README.md)):

| Official OpenLess Live Recording Interop | Horizontal Stadium Pill (`Medium` / `Large`) | Desktop-Matched Settings & Bezel Ear |
| :---: | :---: | :---: |
| ![Android 14 Real Official OpenLess Live Recording Interop](docs/assets/android-v2-openless-interop-recording.png) | ![Android 14 Horizontal Stadium Pill](docs/assets/android-v2-horizontal-dock.png) | ![Android 14 Desktop-Matched Settings & Official OpenLess Detection](docs/assets/android-v2-settings-icons-zh.png) |

| Launcher Icon & 5-Key Vertical Pill | Flush `24×56dp` Mic Bezel Ear | Processing Wave Dots |
| :---: | :---: | :---: |
| ![Android 14 Launcher Icon & 5-Key Vertical Pill](docs/assets/android-v2-launcher-and-dock.png) | ![Android 14 Collapsed Mic Bezel Ear](docs/assets/android-v2-collapsed-ear.png) | ![Android 14 Processing Wave Dots](docs/assets/android-v2-openless-interop-processing.png) |

---

## Companion OpenLess Fork & Upstream PRs

OpenLess Dock works out of the box with official [OpenLess](https://github.com/Open-Less/openless) (`v2.0.4` / `v2.0.5+ GPUI`) on Windows with zero modifications. To make the full tablet + mobile ecosystem even cleaner, we also maintain a lightweight companion fork at **[Adancurusul/openless](https://github.com/Adancurusul/openless)** and upstream improvements via PRs:

- **Windows 11 shadowless recording capsule ([PR #1743](https://github.com/Open-Less/openless/pull/1743))**: Keeps the GPUI capsule shadow within popup bounds and disables Win32 DWM non-client borders so it visually matches OpenLess Dock's shadowless capsule.
- **Android public dock-bridge intents (planned, Route A)**: Adds a minimal ~30-line permission-guarded public Intent/Broadcast contract (`DOCK_TOGGLE_DICTATION` / `DOCK_START` / `DOCK_STOP` / `DOCK_CANCEL` + state updates) so standalone `openless-dock/android` can drive OpenLess Android dictation just like Windows `--toggle-dictation`.

---

## Compatibility

| Area | Support |
| --- | --- |
| **OS** | Windows 10 (1903+) & Windows 11 (22H2–26H2), verified live on Win11 26H2 (200% DPI landscape & portrait) and Win10 19045 (100% DPI) |
| **OpenLess GPUI (Recommended)** | `v2.0.5-Beta+` — auto-detects running `OpenLess.exe` via capsule edge + SQLite WAL write stamp |
| **OpenLess Tauri (Legacy)** | `v2.0.4` and earlier — incremental `openless.log` tailing fallback |
| **Standalone Mode** | Works without OpenLess running as a lightweight floating Backspace / Enter / `Ctrl+Z` keypad |
| **Runtime** | Built-in .NET Framework 4.x — zero external runtimes, no Rust/Node/VS required |

---

## Uninstall

Choose **Quit OpenLess Dock** from the tray menu, then run these commands in PowerShell. They remove the Dock application, your settings, and both shortcuts. To keep your settings, back up `%LOCALAPPDATA%\OpenLessDock\config.json` first. OpenLess itself is unaffected.

```powershell
Remove-Item -LiteralPath "$env:LOCALAPPDATA\OpenLessDock" -Recurse -Force
Remove-Item -LiteralPath (Join-Path ([Environment]::GetFolderPath("Startup")) "OpenLessDock.lnk") -ErrorAction SilentlyContinue
Remove-Item -LiteralPath (Join-Path ([Environment]::GetFolderPath("Desktop")) "OpenLess Dock Settings.lnk") -ErrorAction SilentlyContinue
```

---

## Configuration & CLI Verbs

Stored at `%LOCALAPPDATA%\OpenLessDock\config.json` (external edits hot-reload automatically):

```powershell
$dock = "$env:LOCALAPPDATA\OpenLessDock\OpenLessDock.exe"
& $dock                # Launch dock, or open Settings if already running
& $dock --settings     # Open Settings panel
& $dock --show         # Show floating dock
& $dock --hide         # Hide floating dock
& $dock --toggle       # Toggle dock visibility
& $dock --toggle-pill  # Toggle optional bottom taskbar pill
& $dock --collapse     # Collapse to flush screen-edge ear
& $dock --expand       # Expand full dock
& $dock --reload       # Hot-reload config.json
& $dock --quit         # Exit cleanly
```

Key fields (`schemaVersion: 4`): `language` (`auto` / `zh-CN` / `en`), `displayMode` (`always` / `auto`), `voiceTriggerMode` (`toggle` / `hold`), `orientation` (`vertical` / `horizontal`), `sizePreset` (`compact` / `medium` / `large`), `opacity`, `edgeSnap`, `idleDimEnabled`, `collapsed`, `showTaskbarToggle`.

---

## Platform Roadmap

| Platform | Directory | Status | Native Stack |
| --- | --- | --- | --- |
| **Windows 10 / 11** | [`windows/`](windows/) | **Ready (`v0.1.0`)** | Win32 `WS_EX_NOACTIVATE` + `WM_POINTER` + `SendInput` + COM UIA3 (built-in `csc.exe`, ~110 KB) |
| **Android 8+ (API 26+)** | [`android/`](android/) | **Ready (Android 14 Verified)** | Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService` + signature-authenticated OpenLess Intent bridge |
| **macOS 14+** | [`macos/`](macos/README.md) | Planned | Swift + AppKit `NSPanel` (`.nonactivatingPanel`) + `NSStatusItem` + `CGEvent` + `AXUIElement` |
| **Linux** | *(planned)* | Planned | Wayland `wlr-layer-shell` / X11 + OpenLess Fcitx5 / virtual input |

---

## FAQ

- **Where did the dock go?** Tap the small tab at the screen edge to expand it. If hidden, click the Dock tray icon. In **Text Input** mode, tap inside Notepad or open **OpenLess Dock Settings** from the desktop and select **Always On**.
- **Backspace and Enter work but dictation does not?** Those keys work independently. Start OpenLess, check [microphone access and speech recognition](https://github.com/Open-Less/openless/blob/beta/USAGE.md#first-time-setup), and try again in Notepad.
- **Keys fail in just one app?** Windows blocks a standard Dock process from sending keys to an app running as administrator. Test in a normal Notepad window first.

## License

Licensed under **[GNU AGPL-3.0](LICENSE)**, matching [OpenLess](https://github.com/Open-Less/openless).
