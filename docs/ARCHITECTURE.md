# OpenLess Dock Architecture & Roadmap

This document describes the modular design of **OpenLess Dock (`v0.1.0`)**, its zero-intrusion contract with OpenLess, its bilingual i18n subsystem, and its planned evolution toward `v0.2.0+` and a native Rust/Direct2D engine.

---

## 1. Design Principles

1. **Zero intrusion into OpenLess core**: OpenLess Dock lives outside the OpenLess repository and binary. It never patches, injects DLLs into, or couples to OpenLess's release cycle.
2. **Focus-invisible input**: Every floating surface uses `WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW | WS_EX_TOPMOST | WS_EX_LAYERED` and intercepts `WM_MOUSEACTIVATE` (`MA_NOACTIVATE`) so foreground editors never lose caret focus.
3. **Semantic anchoring over raw pixels**: Coordinates are persisted as `(anchorEdge, anchorYRatio, freeXRatio)` rather than raw screen pixels, and recalculated via live Win32 `GetMonitorInfo` on display/orientation/work-area changes.
4. **Zero-CPU idle discipline**: 60fps animation timers run strictly during active magnetic glides, opacity transitions, or dictation pulses and stop immediately when settled. Surface bitmaps are cached so glide and opacity fades skip GDI+ redraws.

---

## 2. Module Layout (`v0.1.0`)

```text
openless-dock/
├─ windows/                # Native Windows 10/11 implementation (v0.1.0 — Active)
│  ├─ src/
│  │  ├─ AssemblyInfo.cs      # SemVer 0.1.0 assembly metadata
│  │  ├─ Strings.cs           # Built-in i18n catalog (Auto / zh-CN / en) with live switching
│  │  ├─ DockConfig.cs        # Versioned JSON config + atomic save + OpenLessTouch migration
│  │  ├─ NativeInput.cs       # Win32 SendInput, UpdateLayeredWindow, live GetMonitorInfo, Z-order, IPC
│  │  ├─ OpenLessBridge.cs    # Zero-intrusion bridge supporting both GPUI (v2.0.5+) & Tauri (v2.0.4)
│  │  ├─ ModernControls.cs    # Vector glyphs, EdgeTabPath, custom DPI-aware toggle/segment/slider controls
│  │  ├─ DockForm.cs          # Dual-state floating dock engine + tray menu (incl. taskbar pill toggle)
│  │  ├─ TaskbarAnchorForm.cs # Optional bottom taskbar toggle pill (off by default, 0 timer ticks when off)
│  │  ├─ SettingsForm.cs      # Clean bilingual settings dialog (live preview & instant language switch)
│  │  └─ Program.cs           # Single-instance mutex, CLI command router, config hot-reload watcher
│  └─ install.ps1             # Zero-dependency Windows build & startup installer
├─ macos/                  # Native macOS blueprint (Swift NSPanel + NSStatusItem + CGEvent)
│  └─ README.md
├─ docs/
│  ├─ ARCHITECTURE.md      # This document
│  └─ assets/              # Clean, privacy-free screenshots
├─ .github/workflows/
│  └─ release.yml          # Automated Windows csc.exe build & SHA256 artifact workflow
├─ install.ps1             # Root convenience wrapper -> windows/install.ps1
├─ CHANGELOG.md
├─ LICENSE
├─ README.md               # English README
└─ README.zh-CN.md         # Simplified Chinese README
```

---

## 3. OpenLess Dual-Generation State Sync

OpenLess migrated from Tauri (`v2.0.4`) to unified GPUI (`v2.0.5-Beta.2+`). `OpenLessBridge` supports both transparently without touching OpenLess source code:

| OpenLess Generation | Dictation Trigger | Live State Detection |
| --- | --- | --- |
| **GPUI (`v2.0.5+`)** | `openless.exe --toggle-dictation` / `--cancel` | 1. Rising/falling edge of OpenLess's visible `Zed::Window` popup overlay (`WS_EX_TOOLWINDOW \| WS_EX_NOACTIVATE`, width ≥ 200px).<br>2. Metadata write stamp on `%APPDATA%\OpenLess\openless.sqlite3-wal` / `openless.sqlite3` for instant `Processing → Idle` transition upon commit. |
| **Legacy Tauri (`v2.0.4`)** | `openless.exe --toggle-dictation` / `--cancel` | Incremental tail of `%LOCALAPPDATA%\OpenLess\Logs\openless.log`. |

Rising-edge gating prevents OpenLess's 2.5-second post-completion "Done" capsule from falsely re-triggering `Idle → Recording` after SQLite commit already returned the dock to `Idle`.

---

## 4. Internationalization (`Strings.cs`)

- Config key: `"language": "auto" | "zh-CN" | "en"`.
- `"auto"` inspects `CultureInfo.CurrentUICulture.Name`: languages starting with `zh` resolve to `zh-CN`, all others resolve to `en`.
- Switching language in `SettingsForm` saves immediately and rebuilds UI labels, tray menus, and tooltips live with no restart required.

---

## 5. Planned Roadmap

### `v0.1.0` (Current)
- Standalone repo, bilingual docs & UI (`Auto / 简体中文 / English`), dual-state edge-snapping dock, rotation-safe relative anchoring, Z-order TopMost watchdog, GPUI + Tauri OpenLess bridge, GitHub Actions release workflow.

### `v0.2.0` (UX & Multi-Backend Polish)
- **Adaptive Light / Dark / System Theme** matching Windows 11 `AppsUseLightTheme`.
- **Pluggable `VoiceAdapter`**: OpenLess (default) + Windows Voice Typing (`Win+H`) + Custom Hotkey / CLI (for CapsWriter, Typeless, Doubao, etc.).
- **Touch Keyboard Avoidance**: detect `TabTip` / `TextInputHost` occlusion and shift vertically while virtual keyboard is open.
- **Customizable Extra Slots**: Copy (`Ctrl+C`), Paste (`Ctrl+V`), Select All (`Ctrl+A`), `Esc`, `Tab`, plus optional edge-ear swipe gestures.

### `v0.3.0` / `v1.0.0` (Cross-Platform Rust Core + Native Shells)
- Extract a pure Rust **`dock-core`** crate (config schema, edge-anchor/rotation math, animation curves, state machine, i18n catalog, OpenLess CLI/socket bridge) shared across platforms.
- Pair `dock-core` with thin OS-native overlay/input shells rather than forcing a single generic UI framework over incompatible OS focus models:
  - **Windows**: `windows-rs` + Direct2D / DirectComposition (`WS_EX_NOACTIVATE` + `SendInput`, target 3–6 MB RAM, 120Hz+ animations, `WM_POINTER`).
  - **macOS**: Cocoa `NSPanel` (`nonactivatingPanel` + `canJoinAllSpaces`) + `CGEventPost` (Accessibility permission).
  - **Linux**: X11 (`override_redirect` + `XTest`) and Wayland (`wlr-layer-shell` on Sway/Hyprland/KDE + `zwp_virtual_keyboard_v1` / OpenLess's Fcitx5 plugin; note stock GNOME restricts arbitrary client overlays).
  - **Android**: Native Kotlin **`OverlayService`** (`SYSTEM_ALERT_WINDOW` / `TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE`) paired with **`InputMethodService`** (sharing OpenLess's `mobile-ime`) or **`AccessibilityService`**, calling `dock-core` via UniFFI.
- **UI Toolkit Tradeoff (Slint vs. GPUI vs. Native)**:
  - **Slint** is strong for a unified cross-platform Settings window, but its `winit` / `android-activity` backends do *not* solve non-activating system overlays (`WS_EX_NOACTIVATE`, `NSPanel`, `wlr-layer-shell`, Android `OverlayService`), and its triple-license (GPLv3 / Royalty-Free with attribution / Commercial) still requires care alongside GNU AGPL-3.0.
  - **GPUI** (specifically `Open-Less/openless`'s patched vendor GPUI) already solves macOS/Windows/Linux non-activating overlays and matches OpenLess's exact visual language, though Android still requires a native Kotlin overlay/IME host.
