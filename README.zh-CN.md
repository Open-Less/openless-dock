# OpenLess Dock

> 面向 Windows 平板 / 二合一设备的轻量化、零侵入 [OpenLess](https://github.com/Open-Less/openless) 贴边悬浮触控条（`v0.1.0` · Windows 10/11 · ~110 KB 原生单文件 · GNU AGPL-3.0）

[English](README.md) · **简体中文** · [Android 版](android/README.md) · [产品规格](docs/SPEC.md) · [macOS 规划](macos/README.md) · [贡献指南](CONTRIBUTING.md)

![OpenLess Dock 在 Windows 11 26H2 平板桌面上的实拍效果（右侧贴边悬浮条 + 可选底部开关药丸）](docs/assets/desktop-win11.png)

---

## 解决什么痛点？

[**OpenLess**](https://github.com/Open-Less/openless)（[openless.top](https://openless.top)）是一款开源 AI 语音输入软件。在拆掉物理键盘的 Windows 平板 / 二合一设备（如 **ROG 幻 X**、**Surface Pro**、Windows 掌机）上，说完话后想顺手**删错字（退格）、回车发送、撤回上一句或再说一段**，往往被迫呼出占掉半屏的系统触摸键盘。

**OpenLess Dock** 是一个约 **110 KB** 的外部独立原生悬浮插件，**零修改 OpenLess 核心代码**：

- **绝不抢占输入焦点**：Win32 `WS_EX_NOACTIVATE` + 原生 `WM_POINTER` 0ms 触控通道 + `SendInput`，并禁用触屏长按右键圈，点退格、回车或长按说话均不打断光标。
- **短按切换 / 长按说话双模式（零滑动冲突）**：长按模式下语音键专用于按住即录、不支持拖动（彻底杜绝拇指抖动误拖）；短按模式下语音键与其他按键均可整排拖动。
- **智能显示策略**：支持 **始终显示** 与 **仅输入框**（基于 Windows UIA3 + Win32 光标检测，看桌面/刷网页自动隐藏，点进记事本/聊天框/浏览器输入框瞬间浮现）。
- **双态贴边悬浮球**：4 秒静置自动降透明，一键收起为 `24×56dp` 零缝隙贴边悬浮耳，横竖屏旋转永不丢失。
- **底部悬浮胶囊开关（可自由开启 / 关闭，默认关闭）**：默认仅常驻右下角系统托盘，不挡任务栏图标；平板需要底栏 1 步显隐时可随时开启或关闭。

---

## 语音触发模式与按键说明

### 两种语音触发方式（设置页实时切换）

| 模式 | 触发方式 | 拖动规则 | 适用场景 |
| --- | --- | --- | --- |
| **短按切换（默认）** | 点一次开麦，再点一次停止并转写 | 语音键与其余按钮均支持按住拖动移位 | 长段口述、解放双手 |
| **长按说话** | 按住语音键 `0ms` 即刻开麦，松手自动结束并转写（`<180ms` 误碰自动取消） | 语音键专用于长按说话（不支持拖动），拖退格 / 回车 / 底部三点即可移位 | 短句聊天、类微信高频语音 |

### 悬浮条按键一览（可在设置中自由勾选开关）

| 按键 | 默认 | 交互与状态反馈 |
| --- | --- | --- |
| **语音听写** | 开启 | 钴蓝（待机）→ 脉动红（录音中）→ 琥珀动态点（转写中）→ 上屏自动恢复蓝色 |
| **退格** | 开启 | 单击删 1 字；按住不动（0.42s 后 70ms 间隔）平滑连续删除 |
| **回车** | 开启 | 向当前输入框直接发送 `Enter`（发消息 / 换行） |
| **撤回** | 可选 | 录音中取消本次听写；空闲时发送 `Ctrl+Z` |
| **语音修改** | 可选 | 发送 OpenLess 选区语音热键，触发 AI 改写润色 |
| **贴边收起 (`›`/`‹`)** | 自动 | 一键收为 `24×56dp` 贴边悬浮耳（往屏边轻推也可收起），轻点即刻展开 |
| **设置入口 (`···`)** | 开启 | 单击打开实时生效的双语设置面板 |

---

## 实机三态实拍（Windows 11 · 200% DPI）

![OpenLess Dock 展开活跃态、4 秒静置半隐态与贴边悬浮耳实拍](docs/assets/dock-states-zh-CN.png)

---

## 中英文实时切换设置界面

按钮开关、排列方向、尺寸、显示策略、语音触发模式、透明度、贴边磁吸、静置降透明、底部任务栏开关与界面语言全部 **修改即生效，无需重启**：

| 简体中文（`跟随系统` / `中文`） | English（`EN`） |
| :---: | :---: |
| ![OpenLess Dock 简体中文设置界面](docs/assets/settings-zh-CN.png) | ![OpenLess Dock English Settings UI](docs/assets/settings-en.png) |

---

## 系统托盘与底部悬浮胶囊（可自由开启 / 关闭）

默认以 **右下角系统托盘** 作为主入口，**底部任务栏悬浮胶囊默认关闭**，按需随时开启或关闭：

- **开启 / 关闭底部悬浮胶囊的 3 种方式**：
  1. **右键菜单一键勾选**：右键点击右下角托盘图标或悬浮条 → 勾选 / 取消勾选 **「底部任务栏快捷药丸（触屏）」**；
  2. **设置面板实时开关**：打开 **悬浮条设置 → 底部任务栏开关** 一键开 / 关（关闭后彻底释放且零后台定时器）；
  3. **命令行控制**：`OpenLessDock.exe --toggle-pill` / `--show-pill` / `--hide-pill`。
- **右下角托盘直接控制**：左键单击切换悬浮条显隐，双击直达设置（平板用户可将托盘里的蓝麦克风图标拖出 `^` 折叠区常驻任务栏）。

![OpenLess Dock Windows 11 底部任务栏快捷开关药丸开启态与隐藏态实拍](docs/assets/taskbar-toggle-zh-CN.png)

- **钴蓝 + 实心点** = 悬浮条显示中；**低饱和灰 + 空心环** = 已隐藏；单击不抢焦点切换，支持左右拖动定位，右键直达设置。
- 在 Windows 10 上自动探测 `ReBarWindow32` 与 `TrayNotifyWnd` 边界，默认停在「天气资讯」与 `^` 托盘箭头左侧零遮挡。

---

## Windows 10 实机实测（Build 19045 · 100% DPI）

![OpenLess Dock 在 Windows 10 桌面上的展开态、贴边耳柄、右键菜单与智能底栏药丸实拍](docs/assets/win10-showcase-zh-CN.png)

---

## Android 原生版（`android/` · Android 14 API 34 实机实测）

基于 **Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService`** 实现，与 Windows 端共享同一套 `schemaVersion = 4` 配置契约、无阴影石墨悬浮条、`24×56dp` 零缝隙贴边悬浮耳、长按说话零拖移冲突、「仅输入框」自动显隐（兼容 Compose 虚拟语义树）及 OpenLess Intent 桥接协议（详见 [`android/README.md`](android/README.md)）：

| 实测演练场与展开悬浮条 | `24×56dp` 零缝隙贴边悬浮耳 | 实时双语设置页（简体中文） |
| :---: | :---: | :---: |
| ![Android 14 实测演练场与展开悬浮条](docs/assets/android-sandbox-live.png) | ![Android 14 贴边悬浮耳实拍](docs/assets/android-collapsed-ear.png) | ![Android 14 简体中文设置页实拍](docs/assets/android-settings-zh-CN.png) |

---

## 配套 OpenLess Fork 适配说明

OpenLess Dock 在 Windows 上可直接配合官方 [OpenLess](https://github.com/Open-Less/openless)（`v2.0.4` / `v2.0.5+ GPUI`）零修改运行。为进一步打磨触屏桌面与即将到来的 Android 协同体验，我们同时维护了一个轻量适配分支 **[Adancurusul/openless](https://github.com/Adancurusul/openless)**（并向上游持续提交 PR）：

- **Windows 11 无脏边录音胶囊适配（已提交上游 [PR #1743](https://github.com/Open-Less/openless/pull/1743)）**：修复 Windows 11 上 GPUI 录音浮条外圈灰色 DWM 边框/阴影溢出，与无阴影的 OpenLess Dock 同屏视觉完全统一。
- **Android 端公开桥接协议（规划中，路线 A）**：为 OpenLess Android 补充约 30 行受权限保护的公开 Intent/Broadcast（`DOCK_TOGGLE_DICTATION` / `DOCK_START` / `DOCK_STOP` / `DOCK_CANCEL` + 状态广播），让独立的 `openless-dock/android` 也能像 Windows CLI 一样零侵入联动 OpenLess 语音听写。

---

## 兼容性

| 维度 | 支持情况 |
| --- | --- |
| **操作系统** | Windows 10 (1903+) / Windows 11 (22H2–26H2)，已在 Win11 26H2（200% DPI 横竖屏）与 Win10 19045（100% DPI）实机验证 |
| **OpenLess GPUI（推荐）** | `v2.0.5-Beta+`：自动识别运行中的 `OpenLess.exe`，通过录音胶囊边沿 + SQLite WAL 写入戳零延迟同步状态 |
| **OpenLess Tauri（旧版）** | `v2.0.4` 及更早版本：自动兼容增量追踪 `openless.log` |
| **独立模式** | 未启动 OpenLess 时，退格连发、回车、撤回（`Ctrl+Z`）仍可作为独立触屏悬浮键正常使用 |
| **运行依赖** | 系统自带 .NET Framework 4.x，无需安装 Rust、Node.js 或任何额外运行库 |

---

## 快速安装与彻底卸载

### 3 秒本地一键编译安装

直接调用 Windows 内置 `csc.exe` 编译安装：

```powershell
git clone https://github.com/Open-Less/openless-dock.git
cd openless-dock
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

安装脚本会自动编译单文件至 `%LOCALAPPDATA%\OpenLessDock\OpenLessDock.exe`，配置当前用户开机自启与桌面设置快捷方式，并立即启动。

### 零残留卸载（不写注册表，不动 OpenLess 本体）

```powershell
& "$env:LOCALAPPDATA\OpenLessDock\OpenLessDock.exe" --quit
Remove-Item -Recurse -Force "$env:LOCALAPPDATA\OpenLessDock"
Remove-Item -Force "$env:APPDATA\Microsoft\Windows\Start Menu\Programs\Startup\OpenLessDock.lnk" -ErrorAction SilentlyContinue
Remove-Item -Force "$env:USERPROFILE\Desktop\OpenLess Dock Settings.lnk" -ErrorAction SilentlyContinue
```

---

## 配置文件与 CLI 控制

配置位于 `%LOCALAPPDATA%\OpenLessDock\config.json`（修改文件自动热重载）：

```powershell
OpenLessDock.exe              # 启动；若已在运行则唤起设置面板
OpenLessDock.exe --settings   # 打开设置窗口
OpenLessDock.exe --show       # 显示悬浮条
OpenLessDock.exe --hide       # 隐藏悬浮条
OpenLessDock.exe --toggle       # 切换显示 / 隐藏
OpenLessDock.exe --toggle-pill  # 切换底部任务栏药丸
OpenLessDock.exe --collapse     # 收起为贴边耳柄
OpenLessDock.exe --expand       # 展开悬浮条
OpenLessDock.exe --reload       # 热重载 config.json
OpenLessDock.exe --quit         # 优雅退出
```

关键字段（`schemaVersion: 4`）：`language`（`auto` / `zh-CN` / `en`）、`displayMode`（`always` / `auto`）、`voiceTriggerMode`（`toggle` / `hold`）、`orientation`（`vertical` / `horizontal`）、`sizePreset`（`compact` / `medium` / `large`）、`opacity`、`edgeSnap`、`idleDimEnabled`、`collapsed`、`showTaskbarToggle`。

---

## 各平台规划

| 平台 | 目录 | 状态 | 原生技术栈 |
| --- | --- | --- | --- |
| **Windows 10 / 11** | [`windows/`](windows/) | **已可用（`v0.1.0`）** | Win32 `WS_EX_NOACTIVATE` + `WM_POINTER` + `SendInput` + COM UIA3（内置 `csc.exe`，~110 KB） |
| **Android 8+ (API 26+)** | [`android/`](android/) | **已可用（Android 14 实测通过）** | Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService` + OpenLess Intent 桥接 |
| **macOS 14+** | [`macos/`](macos/README.md) | 规划中 | Swift + AppKit `NSPanel`（`.nonactivatingPanel`）+ `NSStatusItem` + `CGEvent` + `AXUIElement` |
| **Linux** | *待建* | 规划中 | Wayland `wlr-layer-shell` / X11 + OpenLess Fcitx5 / 虚拟输入 |

---

## 常见问题

- **对管理员权限（UAC）窗口无效**：受 Windows UIPI 隔离限制，普通权限浮窗无法向管理员权限窗口注入按键，常规软件（浏览器、聊天软件、Office、VS Code、OpenLess 等）均正常响应。
- **不会干扰 OpenLess 官方胶囊**：独立进程运行，不改动 OpenLess 任何文件与配置。

## 开源协议

与 [OpenLess](https://github.com/Open-Less/openless) 保持一致，采用 **[GNU AGPL-3.0](LICENSE)** 协议开源。
