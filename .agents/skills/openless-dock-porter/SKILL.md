---
name: openless-dock-porter
description: Port OpenLess Dock to a new native platform (macOS, Linux, Android) or synchronize features, config schema, CLI verbs, and bilingual strings across platforms while enforcing native-first focus-invisible invariants and interactive QA gates.
---

# OpenLess Dock — Cross-Platform Porting & Feature Sync Skill

Use this skill whenever asked to:
- Add native support for a new OS (`macos/`, `linux/`, `android/`) to `openless-dock`.
- Sync a new button, gesture, config field, or CLI verb across platforms.
- Migrate shared logic into a Rust `dock-core` crate while preserving native platform shells.

---

## Step 1: Load Canonical Contracts (Do Not Improvise)

Read these files before writing a single line of code:
1. `docs/SPEC.md` — full PRD, feature parity spec, `config.json` Schema v4, CLI/IPC verbs, and 7 QA gates.
2. `windows/src/DockConfig.cs` — authoritative reference for config defaults, bounds, and schema migration.
3. `windows/src/Strings.cs` — authoritative reference for all bilingual (`zh-CN` / `en`) keys.
4. `docs/ARCHITECTURE.md` — dual-generation OpenLess bridge (GPUI `v2.0.5+` & Tauri `v2.0.4`) and multi-platform architecture notes.

---

## Step 2: Choose the Native OS Stack (Strict Rules)

Each platform MUST use native OS overlay and input primitives. Never force a generic UI toolkit over incompatible OS focus models.

| Platform | Required Overlay & Focus Layer | Input Injection Layer | Tray / Menu-Bar Entry |
| --- | --- | --- | --- |
| **Windows (`windows/`)** | Win32 `WS_EX_NOACTIVATE \| WS_EX_TOOLWINDOW \| WS_EX_TOPMOST \| WS_EX_LAYERED` + `UpdateLayeredWindow` + `WM_MOUSEACTIVATE` (`MA_NOACTIVATE`) + `WM_TABLET_QUERYSYSTEMGESTURESTATUS` | Win32 `SendInput` (`VK_BACK`, `VK_RETURN`, `Ctrl+Z`) | Bottom-right `NotifyIcon` (optional `TaskbarAnchorForm` pill off by default) |
| **macOS (`macos/`)** | Swift + AppKit `NSPanel` (`.borderless`, `.nonactivatingPanel`, `isFloatingPanel = true`, `level = .statusBar`, `hidesOnDeactivate = false`, `collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]`, `hasShadow = false`) | Quartz `CGEventPost` (`kVK_Delete`, `kVK_Return`, `Cmd+Z`) with Accessibility check | Top-right `NSStatusItem` |
| **Linux (`linux/`)** | Wayland `wlr-layer-shell` (overlay layer, `keyboard_interactivity = None`) with X11 `override_redirect` / `_NET_WM_WINDOW_TYPE_DOCK` fallback | `zwp_virtual_keyboard_v1` / OpenLess `fcitx5-plugin` / X11 `XTest` | StatusNotifierItem / AppIndicator |
| **Android (`android/`)** | Native Kotlin `OverlayService` (`WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY \| FLAG_NOT_FOCUSABLE`) | OpenLess `mobile-ime` (`InputMethodService`) or `AccessibilityService` — **never** try running Slint/winit full-screen Activity as a floating bubble | Notification / Quick Settings Tile |

*(Optional future shared core: extract pure config/state/anchor/i18n/OpenLess-protocol logic into `crates/dock-core/` in Rust and bind to native shells via FFI/UniFFI.)*

---

## Step 3: Implement the 6 Mandatory Modules

Every platform port MUST structure cleanly into these 6 responsibilities:

1. **`ConfigStore`**: Reads/writes canonical `config.json` (`schemaVersion: 4`), applies exact defaults from `docs/SPEC.md §3.1`, writes atomically, and hot-reloads on external edits.
2. **`Strings` (i18n)**: Implements `"auto"` (OS UI locale: `zh*` → `zh-CN`, else `en`), `"zh-CN"`, and `"en"` with **live zero-restart UI refresh**.
3. **`InputInjector`**: Sends Backspace (tap + 420ms/70ms hold-repeat), Enter, Undo (`Ctrl+Z` / `Cmd+Z`), and OpenLess selection-voice hotkey **without stealing focus**.
4. **`OpenLessBridge`**: Locates OpenLess without modifying it, invokes `--toggle-dictation` / `--cancel`, and observes live dictation state (rising-edge overlay + SQLite WAL write stamp for GPUI `v2.0.5+`, log fallback for Tauri `v2.0.4`).
5. **`FloatingDock`**:
   - Dual-state: Shadowless matte-graphite capsule (`#16181E`, concentric radii, single `#1D63ED` cobalt accent) ↔ flush `24×56dp` D-shaped screen-edge ear (`0px` bezel gap).
   - Drag from any button (`10dp` threshold), 60fps+ cubic ease-out magnetic edge snap, push-past-bezel (`≥ 8dp`) collapse, touch-safe 4s idle auto-dim, live display/rotation relative anchoring `(anchorEdge, anchorYRatio)`.
6. **`Tray / MenuBar + Live Settings + Single-Instance IPC`**:
   - Primary control lives in OS tray/menu bar (left-click toggle, double-click Settings without accidental hide, right-click localized menu).
   - Settings applies every change live and switches `Auto / 中文 / EN` instantaneously.
   - Single-instance IPC forwards all verbs in `docs/SPEC.md §3.2`.

---

## Step 4: Cross-Platform Sync Procedure (When Adding a Feature)

When adding a new feature (e.g., adaptive dark/light theme, Copy/Paste slot, or touch-keyboard avoidance):
1. **Update `docs/SPEC.md` first** (new config key, default value, valid bounds, i18n keys, CLI verb if any).
2. Implement in the primary target platform (e.g., `windows/src/`).
3. Record parity status clearly in `docs/SPEC.md` and `README.md` / `README.zh-CN.md` if another platform hasn't ported the new key yet — never silently diverge config key names or semantics!
4. Keep `CHANGELOG.md` updated.

---

## Step 5: Mandatory 7-Gate Interactive Verification

Before marking any task done or opening a PR, verify ALL 7 gates on a **real interactive desktop session** (never rely solely on headless/Session-0 runs):

1. **Focus Test**: Focus a real text editor, type `"ABC"`, tap Dock `Backspace` → editor keeps foreground focus AND text becomes `"AB"`.
2. **State & Geometry Test**: Verify expanded capsule (shadowless), collapsed ear (`0px` flush bezel), magnetic snap, and 4s idle dim.
3. **Display / Rotation Test**: Resize or rotate screen → dock stays strictly inside the live work area at preserved relative Y.
4. **Live i18n Test**: Switch `Auto` → `EN` → `中文` in Settings → zero restart, zero text clipping, zero eaten `&` mnemonics.
5. **Default Cleanliness Test**: Fresh install has `showTaskbarToggle == false` (no surprise taskbar overlays) and tray menu toggles optional controls cleanly.
6. **OpenLess Live Loop**: Trigger Voice with OpenLess running → `Blue → Red → Blue` cleanly (no stuck processing spinner).
7. **Privacy-Safe Visual Artifacts**: Inspect every screenshot yourself before committing under `docs/assets/` — zero chats, zero personal app icons, zero credentials.
