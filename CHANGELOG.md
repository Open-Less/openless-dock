# Changelog

All notable changes to **OpenLess Dock** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0] - 2026-12-30

### Added
- Initial standalone release of **OpenLess Dock** (`OpenLessDock.exe`) for Windows 10 / 11 tablets and 2-in-1 devices.
- **Bilingual UI (English / 简体中文)** with automatic Windows UI language detection (`auto`) and instant live switching in Settings (`Strings.cs`).
- **Dual-state edge-snapping floating dock**:
  - Expanded shadowless matte-graphite pill with configurable buttons (Voice, Backspace with hold-to-repeat, Enter, Undo, Voice Edit, and Settings handle).
  - Flush `24×56dp` screen-edge collapsed ear with one-tap expand, vertical bezel sliding, cross-screen edge flipping, and push-into-bezel collapse gesture.
- **Rotation & DPI resilience**: Win32 `WM_DISPLAYCHANGE` / `WM_SETTINGCHANGE` / `WM_DPICHANGED` listeners + live `GetMonitorInfo` + relative edge anchors `(anchorEdge, anchorYRatio, freeXRatio)` for both the floating dock and bottom taskbar toggle pill.
- **60fps magnetic edge snapping & adaptive idle dimming**: ease-out cubic glide with cached layered surface bitmaps (0% idle CPU) and touch-safe 4-second idle opacity fade.
- **Z-order TopMost watchdog**: foreground-change + periodic topmost enforcement while gracefully yielding to context menus and the Settings dialog.
- **Dual voice trigger modes**: live switching between **Tap Toggle** (`toggle`) and **Hold to Talk** (`hold`, 135 ms drag-discrimination guard + short-hold release protection).
- **Accurate text-input visibility (`displayMode: "auto"`)**: COM UIA3 (`Value.IsReadOnly`, `AriaProperties`, `TextEditPattern`) + Win32 `GetGUIThreadInfo` caret detection (`FocusDetector.cs`), hiding on desktop/read-only web pages and showing immediately in real text inputs.
- **System tray first + optional Win10/11 bottom taskbar pill**: defaults to `showTaskbarToggle: false`; Windows 10 automatically reads `ReBarWindow32` / `TrayNotifyWnd` bounds to avoid News & Interests and the `^` tray chevron.
- **Dual-generation OpenLess bridge**: real-time state sync for both **OpenLess GPUI (`v2.0.5+`)** (via `Zed::Window` overlay edge detection + SQLite WAL commit stamp) and legacy **Tauri (`v2.0.4`)** (`openless.log`).
- Cross-platform specification (`docs/SPEC.md`), native macOS Swift `NSPanel` blueprint (`macos/README.md`), contributor guide (`CONTRIBUTING.md`), AI porting skill (`.agents/skills/openless-dock-porter/SKILL.md`), and GNU AGPL-3.0 license matching OpenLess.
- Automatic one-time settings import when migrating from `%LOCALAPPDATA%\OpenLessTouch\config.json`.
- Zero-dependency `install.ps1` builder and GitHub Actions Windows release workflow.
