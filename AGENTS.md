# AGENTS.md — AI Coding Agent Guide for OpenLess Dock

This repository is **OpenLess Dock**, a native-first, zero-intrusion floating touch dock companion for [OpenLess](https://github.com/Open-Less/openless).

## Mandatory Read-First Context

Before making code or architecture changes, read:
1. [`docs/SPEC.md`](docs/SPEC.md) — authoritative PRD, `config.json` Schema v4, CLI/IPC verbs, i18n keys, and 7 verification gates.
2. [`CONTRIBUTING.md`](CONTRIBUTING.md) — native-first philosophy, multi-platform sync workflow, and coding guardrails.
3. For porting to a new OS (macOS / Linux / Android) or syncing features across platforms, load [`.agents/skills/openless-dock-porter/SKILL.md`](.agents/skills/openless-dock-porter/SKILL.md).

## Hard Invariants (Never Violate)

- **Native-first per platform**: Implement each OS inside its own folder (`windows/`, `macos/`, `linux/`, `android/`) using native non-activating window & input APIs. Do not wrap the floating dock in Electron or focus-stealing generic shells.
- **Zero OpenLess modification**: Never edit OpenLess core. Integrate only via CLI (`--toggle-dictation`, `--cancel`), read-only preferences, and non-invasive state sync.
- **Windows C# 5 compatibility**: Files under `windows/src/` MUST compile cleanly with Windows' built-in `.NET Framework 4.x csc.exe` (no `?.`, `$"..."`, `out var`, `nameof`, or C# 6+ syntax).
- **Never steal focus**: Every floating overlay (dock and optional taskbar pill) must preserve active foreground focus on click/tap/drag/hold.
- **Bilingual parity (`Auto` / `zh-CN` / `en`)**: Never add UI text in only one language. Always keep `README.md` and `README.zh-CN.md` synchronized.
- **Clean defaults**: Keep optional intrusive overlays (such as the Windows bottom taskbar pill `showTaskbarToggle`) **OFF by default** and toggleable from the OS tray/menu bar and Settings.
- **Honest interactive verification**: Never claim UI/visual verification passed from a headless or Session-0 background run alone. Verify on a real interactive desktop and inspect captured screenshots before committing (zero private data).
