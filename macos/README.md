# OpenLess Dock for macOS (Native Blueprint — Planned)

> Status: **Architecture Ready · Implementation Planned after Windows `v0.1.0`**

This directory will host the native **macOS (`macOS 14+`, Apple Silicon & Intel)** version of **OpenLess Dock**, sharing the same configuration schema (`config.json`), bilingual strings (`Auto / 简体中文 / EN`), and OpenLess companion philosophy as [`../windows/`](../windows/).

---

## Why Native Swift + AppKit (`NSPanel`) on macOS?

A floating voice touch/pointer dock on macOS must **never steal focus** from the active editor, float cleanly above full-screen Spaces, and feel indistinguishable from macOS system controls. Native **Swift + AppKit (`NSPanel`) + SwiftUI** solves this cleanly with minimal memory (< 15 MB) and zero framework hacks:

| Capability | Windows (`windows/src/`) | Native macOS Equivalent (`macos/`) |
| --- | --- | --- |
| **Non-activating floating dock** | `WS_EX_NOACTIVATE \| WS_EX_TOOLWINDOW \| WS_EX_TOPMOST \| WS_EX_LAYERED` + `WM_MOUSEACTIVATE` | `NSPanel` with `styleMask = [.borderless, .nonactivatingPanel]`, `isFloatingPanel = true`, `level = .statusBar`, `hidesOnDeactivate = false`, `collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]`, `hasShadow = false`, `isOpaque = false`, `backgroundColor = .clear` |
| **Menu bar / tray quick toggle** | Bottom-right `NotifyIcon` (left-click toggle, right-click menu) | Top-right **`NSStatusItem`** (`NSStatusBar.system.statusItem`) — left-click toggles dock visibility; right-click opens quick menu (Collapse / Show / Settings / Reset / Quit) |
| **Key injection (Backspace / Enter / Undo)** | Win32 `SendInput` (`VK_BACK`, `VK_RETURN`, `Ctrl+Z`) | Quartz **`CGEvent(keyboardEventSource:virtualKey:keyDown:)`** (`kVK_Delete`, `kVK_Return`, `Cmd+Z` with `.maskCommand`) using standard macOS **Accessibility** permission |
| **OpenLess bridge** | `OpenLess.exe --toggle-dictation` / `--cancel` + GPUI window & SQLite WAL | `/Applications/OpenLess.app/Contents/MacOS/OpenLess --toggle-dictation` / `--cancel` + `~/Library/Application Support/OpenLess/openless.sqlite3-wal` & active recording panel check |
| **Voice trigger (`toggle` / `hold`)** | 135 ms drag-safe press-hold timer + `WM_TABLET_QUERYSYSTEMGESTURESTATUS` | `NSEvent` `mouseDown`/`mouseUp` + `135 ms` drag-discrimination timer on `NSView` (works cleanly with trackpad, mouse, and Sidecar/touch) |
| **Text-input focus mode (`displayMode: "auto"`)** | COM UIA3 (`Value.IsReadOnly`, `AriaProperties`, `TextEditPattern`) + Win32 `GetGUIThreadInfo` caret | `AXUIElementCopyAttributeValue` (`kAXFocusedUIElementAttribute`) checking `AXTextField` / `AXTextArea` / `AXComboBox` / editable `AXWebArea` (`AXEditable` / `AXSelectedTextRange`) |
| **Edge snap & multi-display resilience** | Live `GetMonitorInfo` + `WM_DISPLAYCHANGE` + relative `(edge, yRatio)` | `NSScreen.visibleFrame` + `NSApplication.didChangeScreenParametersNotification` + identical relative `(anchorEdge, anchorYRatio)` contract |
| **60/120Hz animations & idle dim** | `UpdateLayeredWindow` + 60fps cubic ease-out glide & opacity fade | `NSAnimationContext` / `CAMediaTimingFunction` frame & `alphaValue` transitions (native ProMotion 120Hz) |

---

## Planned Package Layout (`macos/`)

```text
macos/
├─ Package.swift               # Pure SwiftPM package (zero CocoaPods/Xcode boilerplate required)
├─ Sources/OpenLessDockMac/
│  ├─ AppDelegate.swift        # NSStatusItem menu bar toggle + single-instance lock + CLI flags
│  ├─ DockPanel.swift          # Non-activating NSPanel, magnetic edge snap, flush edge ear, 4s idle dim
│  ├─ DockView.swift           # SwiftUI capsule buttons (Voice toggle/hold / Backspace hold-repeat / Enter / Undo / Edit)
│  ├─ FocusDetector.swift      # AXUIElement focused text-input detector for displayMode="auto"
│  ├─ KeyInjector.swift        # CGEventPost wrapper + Accessibility permission check prompt
│  ├─ OpenLessBridge.swift     # OpenLess.app CLI + SQLite WAL state sync
│  ├─ ConfigStore.swift        # ~/Library/Application Support/OpenLessDock/config.json (shared schema v4)
│  └─ SettingsView.swift       # Native SwiftUI Settings window (live EN / 简体中文 switching)
└─ README.md                   # This file
```

## Shared Contract Across Platforms

All platform implementations in `openless-dock` obey the same core contract so users switching between Windows tablets and macOS / Linux desktops get consistent behavior:
1. Same `config.json` keys (`language`, `orientation`, `sizePreset`, `opacity`, `edgeSnap`, `anchorEdge`, `anchorYRatio`, `idleDimEnabled`, `collapsed`, button toggles).
2. Same dual-state ergonomics (expanded shadowless dock ↔ flush screen-edge ear) and non-activating click behavior.
3. Same zero-intrusion relationship with OpenLess (zero modifications to OpenLess core).
