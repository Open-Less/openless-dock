# Contributing to OpenLess Dock

Welcome! **OpenLess Dock** is a multi-platform, **native-first** floating touch companion for [OpenLess](https://github.com/Open-Less/openless). Whether you are a human developer or an AI coding agent adding a feature or porting to macOS / Linux / Android, this guide explains how the repository stays fast, native, and synchronized across platforms.

---

## 1. Core Contribution Philosophy

1. **Read [`docs/SPEC.md`](docs/SPEC.md) first.** It is our lightweight PRD and cross-platform parity contract (`config.json` v4, CLI/IPC verbs, bilingual keys, UX behaviors, and QA gates).
2. **Default to Native per Platform.**
   - A floating touch dock is 15% UI drawing and 85% OS-specific focus preservation, floating window layers, and keystroke injection.
   - Each platform lives in its own top-level directory (`windows/`, `macos/`, future `linux/`, `android/`) using the OS's cleanest native stack:
     - **Windows (`windows/`)**: Win32 `WS_EX_NOACTIVATE` + `UpdateLayeredWindow` + `SendInput` (currently C# 5 compiled via built-in `csc.exe`, zero external dependencies; future optional Rust `windows-rs` + Direct2D).
     - **macOS (`macos/`)**: Swift + AppKit `NSPanel` (`.nonactivatingPanel`) + `NSStatusItem` + `CGEvent` (see [`macos/README.md`](macos/README.md)).
     - **Linux (`linux/`, planned)**: Rust + Wayland `wlr-layer-shell` / X11 + `zwp_virtual_keyboard_v1` / OpenLess Fcitx5 plugin.
     - **Android (`android/`, planned)**: Native Kotlin `OverlayService` (`SYSTEM_ALERT_WINDOW`) paired with OpenLess `mobile-ime` or `AccessibilityService`.
   - **Do NOT** introduce Electron, WebView overlays, or focus-stealing toolkits for the floating dock surface.
3. **Never modify OpenLess core.** OpenLess Dock is strictly an external companion.

---

## 2. How Multi-Platform Sync Works

Whenever you add a button, setting, gesture, or CLI verb, keep all platforms synchronized in this exact order:

```text
1. Update docs/SPEC.md (Schema v4+, CLI verb, i18n keys, parity table)
        │
        ▼
2. Implement in the reference platform (currently windows/src/)
        │
        ▼
3. Port or file a synced follow-up for sibling platforms (macos/, linux/, android/)
        │
        ▼
4. Update README.md + README.zh-CN.md + CHANGELOG.md (always bilingual!)
```

### Synchronization Rules

- **Configuration keys**: Never rename or break existing `config.json` keys without incrementing `schemaVersion` and writing an automatic lossless migration.
- **Bilingual i18n**: Every UI string added to `windows/src/Strings.cs` (or another platform's catalog) MUST include **both `en` and `zh-CN`** under the exact same key name.
- **Shared defaults**: Defaults in `docs/SPEC.md §3.1` (for example, `orientation: "vertical"`, `edgeSnap: true`, `idleDimEnabled: true`, `showTaskbarToggle: false`, `language: "auto"`) MUST match across all platforms.
- **Visual language**: Match the restrained visual system — shadowless matte-graphite capsule (`#16181E`), concentric corner radii (`outer = inner + pad`), single cobalt accent (`#1D63ED`) for primary active state, pulsing rose-red (`#E11D48`) for recording, amber (`#D97706`) for processing, and monochrome icons matched to stroke weight.

---

## 3. Adding Support for a New Platform

1. Read [`docs/SPEC.md`](docs/SPEC.md) and [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).
2. Create or populate `<platform>/` (`macos/`, `linux/`, or `android/`) with:
   - Native source code implementing all 6 modules (`ConfigStore`, `Strings`, `InputInjector`, `OpenLessBridge`, `FloatingDock`, `TrayOrMenuBar + Settings`).
   - A clean build/install script (e.g., `<platform>/install.sh`) and `<platform>/README.md`.
   - A CI build job in `.github/workflows/release.yml` when ready.
3. Verify all **7 Verification Gates** in [`docs/SPEC.md §4`](docs/SPEC.md#4-platform-verification-gates-definition-of-done) on a real interactive desktop.
4. Update the Multi-Platform table in both [`README.md`](README.md) and [`README.zh-CN.md`](README.zh-CN.md).

---

## 4. Platform-Specific Coding Guardrails

### Windows (`windows/src/*.cs`)
- **Strictly C# 5 syntax**: Must compile cleanly with Windows' built-in `.NET Framework 4.x csc.exe` without installing Visual Studio or .NET SDK. Do **NOT** use C# 6+ syntax (`?.`, `$"..."`, `out var`, `nameof`, expression-bodied members, switch expressions).
- **Avoid WinForms mnemonic traps**: Set `UseMnemonic = false` on all `Label` controls so `&` in English labels (e.g., `"Layout & Display"`) never vanishes.
- **Layered window cleanliness**: Draw alpha explicitly into `Format32bppPArgb` and push via `UpdateLayeredWindow`. Never use `TransparencyKey` or `CS_DROPSHADOW`.

### Screenshots & Privacy Rules
- Always visually inspect every screenshot before committing it under `docs/assets/`.
- **Never commit screenshots containing personal chats, usernames, emails, API keys, or unrelated app windows/icons.** Mask taskbar app icons or capture over a clean neutral backdrop.

---

## 5. Using AI Coding Agents

This repository ships with built-in agent instructions and a reusable porting skill:
- [`AGENTS.md`](AGENTS.md) — auto-loaded guardrails for AI assistants.
- [`.agents/skills/openless-dock-porter/SKILL.md`](.agents/skills/openless-dock-porter/SKILL.md) — step-by-step skill for porting OpenLess Dock to a new OS or synchronizing features across platforms.

---

## 6. Pull Request Checklist

- [ ] Changes adhere to [`docs/SPEC.md`](docs/SPEC.md) (or update `SPEC.md` first for new contracts).
- [ ] Zero OpenLess core files modified.
- [ ] Both English and Simplified Chinese (`en` & `zh-CN`) strings added and verified live (zero clipping).
- [ ] Verified on a **real interactive desktop** (focus never stolen, collapse/expand, display/DPI bounds).
- [ ] Any updated docs/screenshots are bilingual and 100% free of private information.
