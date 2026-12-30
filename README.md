# OpenLess Dock

> A lightweight, zero-intrusion floating touch dock for [OpenLess](https://github.com/Open-Less/openless) on Windows tablets & 2-in-1s (`v0.1.0` · Windows 10/11 · ~110 KB native · GNU AGPL-3.0)

**English** · [简体中文](README.zh-CN.md) · [Android](android/README.md) · [Spec](docs/SPEC.md) · [macOS Plan](macos/README.md) · [Contributing](CONTRIBUTING.md)

![OpenLess Dock live on a Windows 11 26H2 tablet desktop (right-edge dock + optional bottom toggle pill)](docs/assets/desktop-win11.png)

---

## What It Solves

[**OpenLess**](https://github.com/Open-Less/openless) ([openless.top](https://openless.top)) is an open-source AI voice input app. On keyboardless Windows tablets and 2-in-1s (**ROG Flow Z13**, **Surface Pro**, Windows handhelds), dictating is fast — until you need to **delete a typo (Backspace), submit (Enter), undo (Ctrl+Z / Cancel), or trigger the next utterance** without summoning Windows' half-screen touch keyboard.

**OpenLess Dock** is a standalone ~**110 KB** native companion with **zero modification to OpenLess core**:

- **Never steals focus**: Win32 `WS_EX_NOACTIVATE` + native `WM_POINTER` 0 ms touch channel + `SendInput` with touch press-and-hold right-click rings disabled — your caret never drops.
- **Tap Toggle & Hold to Talk (zero drag conflict)**: In Hold-to-Talk mode, the Voice button is dedicated strictly to instant push-to-talk (never drags); in Tap-Toggle mode, every button including Voice supports dragging.
- **Smart visibility**: Switch between **Always On** and **Text Input** (Windows UIA3 + Win32 caret detection hides on desktop/read-only web pages and pops up instantly in real text inputs).
- **Dual-state edge dock**: Softly dims after 4 s idle, collapses into a flush `24×56dp` screen-edge ear, and re-anchors cleanly across landscape ↔ portrait rotations.
- **Toggleable bottom taskbar pill (off by default)**: Quietly lives in the system tray out of the box; turn the optional bottom taskbar pill on or off anytime via tray menu, Settings, or CLI.

---

## Voice Trigger Modes & Action Buttons

### Voice Trigger Modes (Live-Switchable in Settings)

| Mode | Trigger Behavior | Drag Behavior | Best For |
| --- | --- | --- | --- |
| **Tap Toggle (Default)** | Tap once to start, tap again to stop & transcribe | Voice and all other keys support drag-to-move | Long hands-free dictation |
| **Hold to Talk** | Press Voice for instant `0 ms` recording; release to transcribe (`<180 ms` stray taps auto-cancel) | Voice is dedicated to hold-to-talk (never drags); drag Backspace / Enter / `···` handle to move | Fast chat replies |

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

## Live Bilingual Settings (`EN` / `简体中文`)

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
  3. **CLI**: `OpenLessDock.exe --toggle-pill` / `--show-pill` / `--hide-pill`.
- **Direct system tray control**: left-click toggles dock visibility; double-click opens Settings (tablet users can drag the blue mic icon out of the `^` overflow tray onto the visible taskbar).

![OpenLess Dock Windows 11 optional bottom taskbar toggle pill active vs hidden](docs/assets/taskbar-toggle-en.png)

- **Cobalt + solid dot** = visible; **muted slate + hollow ring** = hidden. Tap without stealing focus, drag horizontally to position, right-click for Settings.
- On Windows 10, automatically detects `ReBarWindow32` & `TrayNotifyWnd` bounds to sit cleanly left of News & Interests and the `^` tray chevron.

---

## Verified on Windows 10 (Build 19045 · 100% DPI)

![OpenLess Dock verified live on Windows 10: dock, 0px edge ear, context menu, and smart taskbar pill](docs/assets/win10-showcase-en.png)

---

## Android Companion (`android/` · Verified on Android 14 API 34)

Native **Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService`** companion sharing the exact `schemaVersion = 4` config contract, shadowless matte-graphite capsule, flush `24×56dp` edge ear, Hold-to-Talk zero-drag policy, `"Text Input"` auto-visibility (including Jetpack Compose virtual semantics trees), and OpenLess Intent bridge ([`android/README.md`](android/README.md)):

| Live Sandbox & Floating Dock | Flush `24×56dp` Edge Ear | Live Bilingual Settings (`EN`) |
| :---: | :---: | :---: |
| ![Android 14 Live Sandbox & Floating Dock](docs/assets/android-sandbox-live.png) | ![Android 14 Collapsed Edge Ear](docs/assets/android-collapsed-ear.png) | ![Android 14 English Settings](docs/assets/android-settings-en.png) |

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

## Install & Clean Uninstall

### 3-Second Local Build & Install

Compiles natively using Windows' built-in `csc.exe`:

```powershell
git clone https://github.com/Open-Less/openless-dock.git
cd openless-dock
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

Compiles `%LOCALAPPDATA%\OpenLessDock\OpenLessDock.exe`, creates current-user Startup + Desktop Settings shortcuts, migrates any legacy `OpenLessTouch` config, and launches immediately.

### Clean Uninstall (Zero Registry Keys, Zero Changes to OpenLess)

```powershell
& "$env:LOCALAPPDATA\OpenLessDock\OpenLessDock.exe" --quit
Remove-Item -Recurse -Force "$env:LOCALAPPDATA\OpenLessDock"
Remove-Item -Force "$env:APPDATA\Microsoft\Windows\Start Menu\Programs\Startup\OpenLessDock.lnk" -ErrorAction SilentlyContinue
Remove-Item -Force "$env:USERPROFILE\Desktop\OpenLess Dock Settings.lnk" -ErrorAction SilentlyContinue
```

---

## Configuration & CLI Verbs

Stored at `%LOCALAPPDATA%\OpenLessDock\config.json` (external edits hot-reload automatically):

```powershell
OpenLessDock.exe              # Launch dock, or open Settings if already running
OpenLessDock.exe --settings   # Open Settings panel
OpenLessDock.exe --show       # Show floating dock
OpenLessDock.exe --hide       # Hide floating dock
OpenLessDock.exe --toggle       # Toggle dock visibility
OpenLessDock.exe --toggle-pill  # Toggle optional bottom taskbar pill
OpenLessDock.exe --collapse     # Collapse to flush screen-edge ear
OpenLessDock.exe --expand       # Expand full dock
OpenLessDock.exe --reload       # Hot-reload config.json
OpenLessDock.exe --quit         # Exit cleanly
```

Key fields (`schemaVersion: 4`): `language` (`auto` / `zh-CN` / `en`), `displayMode` (`always` / `auto`), `voiceTriggerMode` (`toggle` / `hold`), `orientation` (`vertical` / `horizontal`), `sizePreset` (`compact` / `medium` / `large`), `opacity`, `edgeSnap`, `idleDimEnabled`, `collapsed`, `showTaskbarToggle`.

---

## Platform Roadmap

| Platform | Directory | Status | Native Stack |
| --- | --- | --- | --- |
| **Windows 10 / 11** | [`windows/`](windows/) | **Ready (`v0.1.0`)** | Win32 `WS_EX_NOACTIVATE` + `WM_POINTER` + `SendInput` + COM UIA3 (built-in `csc.exe`, ~110 KB) |
| **Android 8+ (API 26+)** | [`android/`](android/) | **Ready (Android 14 Verified)** | Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService` + OpenLess Intent bridge |
| **macOS 14+** | [`macos/`](macos/README.md) | Planned | Swift + AppKit `NSPanel` (`.nonactivatingPanel`) + `NSStatusItem` + `CGEvent` + `AXUIElement` |
| **Linux** | *(planned)* | Planned | Wayland `wlr-layer-shell` / X11 + OpenLess Fcitx5 / virtual input |

---

## FAQ

- **Elevated (Administrator / UAC) windows**: Windows UIPI prevents standard-privilege overlays from injecting keys into elevated windows. All regular apps (browsers, chat apps, VS Code, Office, OpenLess) work seamlessly.
- **Zero interference with OpenLess's official capsule**: Runs strictly as a separate process (`OpenLessDock.exe`) and never modifies OpenLess files.

## License

Licensed under **[GNU AGPL-3.0](LICENSE)**, matching [OpenLess](https://github.com/Open-Less/openless).
