# OpenLess Dock — Product & Cross-Platform Parity Specification (`v0.1.0`)

> **Single Source of Truth (PRD / Milestone Spec)** for all platform implementations of **OpenLess Dock** (`windows/`, `macos/`, future `linux/` & `android/`).  
> Every human contributor and AI coding agent MUST keep implementations aligned with the contracts and acceptance gates below.

---

## 1. Product Goal & Hard Invariants

**Problem**: On touch-first or keyboardless devices (Windows tablets/2-in-1s, handheld PCs, and pointer-only desktop workflows), dictating speech with [OpenLess](https://github.com/Open-Less/openless) is fast — but deleting typos (`Backspace`), sending (`Enter`), undoing (`Ctrl/Cmd+Z` or canceling dictation), or re-triggering the mic normally forces an oversized system virtual keyboard onto half the screen.

**Solution**: An ultra-light, external, **native-first** floating touch dock and system tray / menu-bar controller that works alongside OpenLess without modifying OpenLess.

### Non-Negotiable Invariants

1. **Zero Intrusion into OpenLess Core**: Never patch OpenLess source files, binaries, or installers. Communicate strictly via OpenLess's official CLI flags (`--toggle-dictation`, `--cancel`), read-only preferences, and non-invasive state observation.
2. **Native-First per Platform**: Every platform MUST use its native OS overlay & input primitives (no Electron, no heavy cross-platform runtime wrappers that break non-activating window semantics or consume hundreds of MB of RAM).
3. **Never Steal Input Focus**: Clicking, tapping, holding, or dragging the floating dock or optional bottom taskbar pill MUST NEVER take keyboard focus away from the active foreground application or drop the text caret.
4. **Zero Idle CPU**: Animation timers (magnetic edge glide, opacity fade, dictation pulse) MUST stop automatically when settled. Disabled optional features (such as the bottom taskbar pill when off) MUST run zero background timers.
5. **Bilingual First-Class (`Auto` / `zh-CN` / `en`)**: Every user-visible string MUST exist in both English and Simplified Chinese and switch **live with zero restart**.
6. **Clean Out-of-the-Box Defaults**: Do not clutter the user's taskbar or desktop with unrequested widgets on first launch. The OS system tray / menu bar is the primary default control entry.

---

## 2. Milestone `v0.1.0` Feature Parity Spec

Every platform implementation targeting `v0.1.0` parity MUST deliver the following capabilities:

### 2.1 Action Buttons & Visual States

| Button Key | Default On | Tap Action | Hold / Context Action | Visual Rules |
| --- | --- | --- | --- | --- |
| **Voice** (`showVoice`) | `true` | `toggle` mode: tap to start/stop OpenLess `--toggle-dictation` (draggable like all other keys) | `hold` mode (`voiceTriggerMode: "hold"`): dedicated push-to-talk (Voice button NEVER drags; native `WM_POINTERDOWN`/`UP` starts recording at `0 ms`, releases to stop & transcribe; `<180 ms` stray taps auto-cancel; `180–380 ms` short utterances use deferred stop guard) | Single cobalt accent (`#1D63ED`) idle; pulsing rose-red (`#E11D48`) stop-square + animated ring while recording; amber (`#D97706`) animated 3-dot wave while processing. |
| **Backspace** (`showBackspace`) | `true` | Inject 1 `Backspace` / `Delete` keystroke | Press & hold (`420 ms` delay → `70 ms` repeat) sends continuous deletes; highlights with accent while repeating. | Calm graphite circle (`#232730`), monochrome icon. |
| **Enter** (`showEnter`) | `true` | Inject `Return` / `Enter` keystroke | — | Calm graphite circle, monochrome return glyph. |
| **Undo** (`showUndo`) | `false` | If dictating: cancel OpenLess session (`--cancel` / `Esc`); if idle: inject `Ctrl+Z` (Win/Linux) or `Cmd+Z` (macOS). | — | Calm graphite circle, monochrome undo arc. |
| **Voice Polish** (`showEdit`) | `false` | Inject OpenLess's configured selection-voice hotkey. | — | Calm graphite circle, monochrome pencil glyph. |
| **Collapse Chevron** | Auto (when ≥1 action button) | Collapse dock smoothly into flush screen-edge ear. | — | Quiet muted chevron pointing toward anchored bezel (`›` on right edge, `‹` on left edge) below hairline divider. |
| **Settings Handle** (`showSettingsButton`) | `true` | Open Settings window. | — | Quiet 3-dot handle (`···`) below collapse chevron. |

### 2.2 Dual-State Floating Ergonomics

- **Expanded State**:
  - Shadowless matte-graphite capsule (`rgba(22,24,30,0.95)`) with crisp `1px` light edge hairline (`rgba(255,255,255,0.21)`). **Never** rely on OS window drop shadows that create dirty grey borders on transparent layered windows.
  - Concentric geometry: `outerRadius = innerButtonRadius + capsulePadding`.
  - Supports **Vertical** (default) and **Horizontal** orientations, and 3 button size presets: `compact` (`30dp`), `medium` (`34dp`), `large` (`40dp`).
  - **Drag from anywhere**: Dragging any button past `10dp` cancels tap/hold-repeat and moves the entire dock.
- **Collapsed Edge-Ear State (`24×56dp`)**:
  - Flush D-shaped tab glued `0px` against the left or right screen bezel (straight edge against bezel, rounded inward face).
  - Displays a compact vertical status bar along the bezel edge (blue idle / pulsing red recording / amber processing) + centered microphone glyph.
  - Single tap expands immediately; vertical drag repositions `anchorYRatio`; horizontal cross-screen drag flips `anchorEdge` (`left` ↔ `right`).
- **Push-Past-Bezel Collapse**: Dragging the expanded dock `≥ 8dp` past the left or right screen edge automatically collapses it into the edge ear on release.
- **Magnetic Edge Snap (`edgeSnap: true`)**: On drag release, glides smoothly (`~185 ms`, 60fps+ cubic ease-out) to `10dp` inset from the nearest left/right work-area edge.
- **4-Second Adaptive Idle Dimming (`idleDimEnabled: true`)**:
  - Softly fades to `effectiveIdleOpacity = min(idleOpacity, max(22, opacity - 22))` after `idleSeconds` (default `4s`) of inactivity.
  - Must be **touch-safe**: a stationary phantom cursor left by a finger tap MUST NOT block idle dimming (only real cursor motion `> 2px`, press, or active dictation wakes it).
  - Never dims while recording/processing or while Settings is open.
- **Display / Orientation Resilience**:
  - Persist position semantically via `(anchorEdge, anchorYRatio, freeXRatio)` rather than trusting raw pixels across screen changes.
  - Listen for display resolution, DPI, work-area, and tablet landscape ↔ portrait rotation events and immediately recalculate coordinates against the live work area.

### 2.3 Control Entry Points (System Tray / Menu Bar + Optional Taskbar Pill)

- **Primary Entry (All Desktop Platforms — Default)**:
  - Native OS tray/menu-bar icon (`NotifyIcon` on Windows, `NSStatusItem` on macOS, StatusNotifier/AppIndicator on Linux).
  - **Left-click**: Toggle floating dock visibility (1-tap friendly).
  - **Double-click**: Open Settings **without** leaving the dock accidentally hidden.
  - **Right-click Menu** (localized live):
    1. Collapse to edge ear / Expand dock
    2. Hide dock / Show dock
    3. *(Windows only, checkable)* Taskbar Toggle Pill (Touch)
    4. *(separator)*
    5. Settings...
    6. Reset position
    7. *(separator)*
    8. Open OpenLess
    9. Quit OpenLess Dock
- **Optional Bottom Taskbar Toggle Pill (Windows — Default `false`)**:
  - Compact `46×20dp` non-activating layered pill anchored on the taskbar (blue + solid dot when dock visible; muted slate + hollow ring when hidden).
  - On Windows 10 (without Win11's `DesktopWindowContentBridge`), automatically detects `ReBarWindow32.Right` and `TrayNotifyWnd.Left` so the default placement sits cleanly left of News & Interests and the `^` tray chevron with zero overlap.
  - Supports horizontal drag (persisting relative right-edge offset across rotations) and right-click to open Settings.
  - MUST stop all background timers when disabled (`showTaskbarToggle == false`).
- **Text-Input Auto-Visibility (`displayMode: "auto"`)**:
  - Must distinguish real writable text inputs from non-editable surfaces: reject desktop icons (`ListItem`), read-only web `Document`s (`Value.IsReadOnly == true` or `AriaProperties` `readonly=true`), read-only `<input readonly>`, sliders (`Slider`), dropdown `<select>` (`ComboBox`), buttons, and shell chrome.
  - Must detect native `Edit` controls, Win32/RichEdit active carets (`GetGUIThreadInfo`), writable native `Document`s (Notepad, terminals, Word), ARIA `textbox`/`searchbox`, and web `contenteditable` composers (Feishu, Notion, Slack, web chats).
  - While Settings is open, keep the dock visible only when Settings is actively focused (so clicking onto Desktop or a read-only webpage lets the user test `"auto"` immediately without closing Settings).

### 2.4 Live Settings Window

- Single-column clean visual hierarchy (one cobalt accent, hairline dividers, monochrome icon badges, zero box-in-box clutter).
- Controls apply **immediately** on toggle/slide/segment click (no "Apply" button).
- Includes live **Language** segmented control (`Auto | 中文 | EN`) that updates window title, labels, hints, buttons, and tray menu in place.
- Must fit comfortably inside `1024×768 @ 100% DPI` AND `2560×1600 @ 200% DPI` without scrollbars or clipped labels.

---

## 3. Shared Cross-Platform Contracts

All platform implementations MUST maintain 1:1 parity on the following three contracts so configs, scripts, and docs remain interoperable.

### 3.1 Configuration File (`config.json`, `schemaVersion: 4`)

**Storage locations**:
- **Windows**: `%LOCALAPPDATA%\OpenLessDock\config.json`
- **macOS**: `~/Library/Application Support/OpenLessDock/config.json`
- **Linux**: `${XDG_CONFIG_HOME:-~/.config}/openless-dock/config.json`
- **Android**: App internal files dir `openless-dock/config.json`

| Key | Type | Default | Allowed Values / Bounds |
| --- | --- | --- | --- |
| `schemaVersion` | `int` | `4` | Current schema version |
| `language` | `string` | `"auto"` | `"auto"` \| `"zh-CN"` \| `"en"` |
| `enabled` | `bool` | `true` | Master dock visibility |
| `showVoice` | `bool` | `true` | Voice dictation button |
| `showBackspace` | `bool` | `true` | Backspace (tap + hold-repeat) |
| `showEnter` | `bool` | `true` | Enter / Return |
| `showUndo` | `bool` | `false` | Cancel dictation / `Ctrl\|Cmd+Z` |
| `showEdit` | `bool` | `false` | OpenLess selection voice hotkey |
| `showSettingsButton` | `bool` | `true` | Quiet 3-dot handle on dock |
| `showTaskbarToggle` | `bool` | `false` | Optional Windows taskbar pill (default OFF) |
| `orientation` | `string` | `"vertical"` | `"vertical"` \| `"horizontal"` |
| `sizePreset` | `string` | `"medium"` | `"compact"` \| `"medium"` \| `"large"` |
| `displayMode` | `string` | `"always"` | `"always"` \| `"auto"` (text-focus only) |
| `voiceTriggerMode` | `string` | `"toggle"` | `"toggle"` (tap to start/stop) \| `"hold"` (hold to talk, release to transcribe) |
| `opacity` | `int` | `90` | `45..=100` |
| `edgeSnap` | `bool` | `true` | Magnetic snap to left/right edge |
| `anchorEdge` | `string` | `"right"` | `"left"` \| `"right"` |
| `anchorYRatio` | `double` | `0.60` | `0.0..=1.0` |
| `freeXRatio` | `double` | `0.96` | `0.0..=1.0` |
| `idleDimEnabled` | `bool` | `true` | 4s idle dim |
| `idleOpacity` | `int` | `42` | `20..=85` (clamped ≤ `opacity - 22`) |
| `idleSeconds` | `int` | `4` | `2..=15` |
| `collapsed` | `bool` | `false` | Flush screen-edge ear state |
| `hasCustomPosition` | `bool` | `false` | Whether user manually dragged dock |
| `x`, `y` | `int` | `0`, `0` | Last computed screen coordinates (informational) |

Saves MUST be atomic (write `.tmp` then replace) and external edits MUST hot-reload automatically.

### 3.2 CLI & Single-Instance IPC Verbs

Launching a second instance MUST forward the command over single-instance IPC (Windows Named Pipe `OpenLessDock_IPC_v1`, Unix Domain Socket `openless-dock.sock` on macOS/Linux) and exit immediately:

| Flag | IPC Verb | Behavior |
| --- | --- | --- |
| *(no args, already running)* | `settings` | Bring Settings window to front |
| `--settings` / `-s` | `settings` | Open Settings window |
| `--show` | `show` | Show floating dock |
| `--hide` | `hide` | Hide floating dock |
| `--toggle` / `-t` | `toggle` | Toggle floating dock visibility |
| `--toggle-pill` | `toggle-pill` | Toggle optional taskbar pill (Windows) |
| `--show-pill` / `--hide-pill` | `show-pill` / `hide-pill` | Explicitly show/hide taskbar pill |
| `--collapse` / `--expand` | `collapse` / `expand` | Collapse to edge ear / expand dock |
| `--reload` | `reload` | Hot-reload `config.json` immediately |
| `--quit` / `--exit` | `quit` | Exit cleanly |

### 3.3 Localization Catalog Parity

Canonical reference: [`../windows/src/Strings.cs`](../windows/src/Strings.cs).  
Every new user-facing string MUST define both `en` and `zh-CN` entries under the same dotted key namespace (`app.*`, `status.*`, `menu.*`, `sec.*`, `btn.*`, `lbl.*`, `seg.*`, `hint.*`, `act.*`, `err.*`).

### 3.4 OpenLess Companion Bridge Contract

- **Triggering dictation**: Spawn running/installed OpenLess executable with `--toggle-dictation` (Voice) or `--cancel` (Undo while dictating).
- **Live state sync (GPUI v2.0.5+ & Tauri v2.0.4)**:
  - **GPUI**: Detect OpenLess's visible recording overlay window (rising/falling edge) + monitor OpenLess's `openless.sqlite3-wal` / `openless.sqlite3` write stamp for instant `Processing → Idle` reset upon commit. Rising-edge gating MUST prevent OpenLess's post-insertion "Done" toast (~2.5s) from falsely re-entering `Recording`.
  - **Legacy Tauri**: Incremental tail of `openless.log` as fallback.
  - **Standalone fallback**: When OpenLess is not running, Backspace / Enter / Undo (`Ctrl/Cmd+Z`) MUST continue working cleanly.

---

## 4. Platform Verification Gates (Definition of Done)

No platform port or feature PR is complete until ALL 7 checks pass on a **real interactive desktop** (never claim pass from headless/background-session runs alone):

1. **Zero Focus Steal**: Open a real text editor (Notepad / TextEdit / gedit), type `"ABC"`, click the floating dock's `Backspace` button → foreground window handle stays unchanged AND text becomes `"AB"`.
2. **Dual-State Geometry**: Verify expanded capsule is shadowless & crisp, collapsed ear sits `0px` flush against the bezel, and magnetic snap glides cleanly on release.
3. **Display / Rotation Survival**: Switch resolution, DPI, or landscape ↔ portrait orientation → dock stays completely inside the live work area at its preserved `(anchorEdge, anchorYRatio)`.
4. **Live Bilingual Switching**: Switch `Auto` → `EN` → `中文` in Settings → title, labels, hints, buttons, and tray menu update immediately with zero clipping or missing `&` characters.
5. **Default Cleanliness**: Fresh install starts with `showTaskbarToggle == false` (no surprise taskbar overlay) and tray right-click menu cleanly toggles optional features.
6. **OpenLess Live Loop**: Tap Voice with live OpenLess running → `Idle (Blue) → Recording (Red) → Idle (Blue)` with no stuck processing spinner.
7. **Zero-Privacy Visual Proof**: Capture & inspect live screenshots of every changed UI surface, ensuring zero personal chats, usernames, emails, or unrelated app windows appear.
8. **Text-Input Visibility Accuracy (`displayMode: "auto"`)**: Verify live that the dock hides on Desktop, read-only web pages, readonly inputs, and sliders, and reappears immediately when focusing Notepad, `<input>`, `<textarea>`, and `contenteditable` editors.
