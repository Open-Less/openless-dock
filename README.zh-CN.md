# OpenLess Dock

[English](README.md) · **简体中文** · [Android 版](android/README.md) · [产品规格](docs/SPEC.md) · [macOS 规划](macos/README.md) · [贡献指南](CONTRIBUTING.md)

在 Windows 平板、二合一电脑或掌机上，不用展开触摸键盘就能听写、退格和回车。**OpenLess Dock** 是 [OpenLess](https://github.com/Open-Less/openless) 的独立触屏悬浮条。OpenLess 负责录音、转写和插入文字，Dock 把常用按键放在屏幕边缘。

[安装与首次听写](#安装与首次听写) · [按键说明](#语音触发模式与按键说明) · [常见问题](#常见问题) · [卸载](#卸载) · [OpenLess 使用指南](https://github.com/Open-Less/openless/blob/beta/USAGE.zh.md)

## 安装与首次听写

Dock 现已支持 **Windows 10/11** 与 **Android 8+（API 26+，详见 [`android/`](android/README.md)）**。macOS 与 Linux 进度见[各平台规划](#各平台规划)。

### 1. 配置 OpenLess

[下载官方 Windows 版 OpenLess](https://github.com/Open-Less/openless/releases/latest)，按照[首次配置指南](https://github.com/Open-Less/openless/blob/beta/USAGE.zh.md#首次配置)授予麦克风权限、配置语音识别服务，然后保持 OpenLess 运行。已经能用 OpenLess 听写的用户可以直接进行下一步。只用退格和回车时可跳过这一步。

### 2. 安装悬浮条

在本仓库选择 **Code → Download ZIP**，解压后进入包含 `install.ps1` 和 `windows` 文件夹的根目录，在此处打开 PowerShell。已安装 Git 的用户也可以用下面两条命令获取源码。

```powershell
git clone https://github.com/Open-Less/openless-dock.git
Set-Location openless-dock
```

两种方式都在仓库根目录运行以下命令。安装脚本用 Windows 自带的 `csc.exe` 编译并启动 Dock，创建当前用户的登录启动项和桌面快捷方式 **OpenLess Dock Settings**。

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

### 3. 在记事本里试说一句

1. 打开记事本，轻点空白处放好光标。
2. 点一下屏幕右侧悬浮条上的麦克风，说「明天上午十点开会」，再点一次结束。等文字出现在光标处。
3. 点「退格」删掉最后一个字，点「回车」另起一行。在聊天软件里，回车可能会直接发送消息。

想按住说话时，点 `···`，在「语音触发」中选择「长按说话」。按住麦克风录音，松开转写。此时可拖动 `···` 移动悬浮条。

悬浮条使用 Windows 原生窗口，点按或拖动时，光标留在原来的输入框。点箭头能把悬浮条收至屏幕边缘，再点一下即可展开。想让它只在编辑文字时出现，可在「显示策略」中选「仅输入框」。

![Windows 11 平板上的贴边悬浮条与底部开关（底部开关默认关闭）](docs/assets/desktop-win11.png)

---

## 语音触发模式与按键说明

### 两种语音触发方式（设置页实时切换）

| 模式 | 触发方式 | 拖动规则 | 适用场景 |
| --- | --- | --- | --- |
| **短按切换（默认）** | 点一次开麦，再点一次停止并转写 | 语音键与其余按钮均支持按住拖动移位 | 长段口述、解放双手 |
| **长按说话** | 按住语音键开始录音，松手自动结束并转写（`<180ms` 误碰自动取消） | 语音键专用于长按说话（不支持拖动），拖退格 / 回车 / 底部三点即可移位 | 短句聊天、类微信高频语音 |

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

## 双端统一品牌 Logo 与中英文实时切换设置界面

Windows 端（`.ico` 应用图标、任务栏、系统托盘、设置页顶栏）与 Android 端（自适应桌面图标、单色状态栏通知图标、设置页顶栏）采用同一套 OpenLess 家族几何品牌标识——高对比石墨开口环 + 哑光深灰竖排迷你悬浮胶囊 + 钴蓝语音主点：

| 双端品牌 Logo 规范预览（`256px` → `16px`） | Windows 10 实机新版 Logo 与设置页 | Android 14 应用抽屉与官方 OpenLess 并排 |
| :---: | :---: | :---: |
| ![OpenLess Dock 品牌 Logo 预览](docs/assets/openless-dock-logo-preview.png) | ![Windows 10 实机新版品牌 Logo 与设置页](docs/assets/win10-new-logo-settings.png) | ![Android 14 应用抽屉官方 OpenLess 与 OpenLess Dock 并排对比](docs/assets/android-v2-new-logo-drawer.png) |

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
  3. [命令行控制](#配置文件与-cli-控制)支持 `--toggle-pill`、`--show-pill` 和 `--hide-pill`。
- **右下角托盘直接控制**：左键单击切换悬浮条显隐，双击直达设置（平板用户可将托盘里的 OpenLess Dock 品牌图标拖出 `^` 折叠区常驻任务栏）。

![OpenLess Dock Windows 11 底部任务栏快捷开关药丸开启态与隐藏态实拍](docs/assets/taskbar-toggle-zh-CN.png)

- **钴蓝 + 实心点** = 悬浮条显示中；**低饱和灰 + 空心环** = 已隐藏；单击不抢焦点切换，支持左右拖动定位，右键直达设置。
- 在 Windows 10 上自动探测 `ReBarWindow32` 与 `TrayNotifyWnd` 边界，默认停在「天气资讯」与 `^` 托盘箭头左侧零遮挡。

---

## Windows 10 实机实测（Build 19045 · 100% DPI）

![OpenLess Dock 在 Windows 10 桌面上的展开态、贴边耳柄、右键菜单与智能底栏药丸实拍](docs/assets/win10-showcase-zh-CN.png)

---

## Android 原生版（`android/` · Android 14 API 34 与官方 OpenLess 真机实测联调）

基于 **Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService`** 实现，与 Windows 桌面端 1:1 对齐同心跑道药丸胶囊、圆形按钮、矢量图标与麦克风贴边耳，支持实时切换 **竖排 / 横排** 与 **紧凑 / 标准 / 大号** 三档尺寸、长按说话零拖移冲突、「仅输入框」自动显隐，以及 **双模 OpenLess Android 联调**（已实测零修改直连官方 `OpenLess_2.0.5-Beta.1` 触发真实录音转写 + 保留签名认证 Route A 桥接协议；详见 [`android/README.md`](android/README.md)）：

| 官方 OpenLess 真机实时录音联调 | 横排胶囊悬浮条（支持紧凑/标准/大号） | 桌面同款图标设置页与自动识别 |
| :---: | :---: | :---: |
| ![Android 14 官方 OpenLess 实时录音联调](docs/assets/android-v2-openless-interop-recording.png) | ![Android 14 横排跑道药丸悬浮条](docs/assets/android-v2-horizontal-dock.png) | ![Android 14 桌面同款图标设置页与官方 OpenLess 识别](docs/assets/android-v2-settings-icons-zh.png) |

| 新版启动图标与全 5 键竖排胶囊 | `24×56dp` 麦克风贴边悬浮耳 | 停止录音与三点波浪转写态 |
| :---: | :---: | :---: |
| ![Android 14 启动图标与全 5 键竖排胶囊](docs/assets/android-v2-launcher-and-dock.png) | ![Android 14 麦克风贴边悬浮耳实拍](docs/assets/android-v2-collapsed-ear.png) | ![Android 14 三点波浪转写态实拍](docs/assets/android-v2-openless-interop-processing.png) |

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

## 卸载

在系统托盘菜单中选择「退出 OpenLess Dock」，再在 PowerShell 中运行以下命令。它们会删除 Dock 程序、个人配置和两个快捷方式。若想保留设置，请先备份 `%LOCALAPPDATA%\OpenLessDock\config.json`。OpenLess 主程序不受影响。

```powershell
Remove-Item -LiteralPath "$env:LOCALAPPDATA\OpenLessDock" -Recurse -Force
Remove-Item -LiteralPath (Join-Path ([Environment]::GetFolderPath("Startup")) "OpenLessDock.lnk") -ErrorAction SilentlyContinue
Remove-Item -LiteralPath (Join-Path ([Environment]::GetFolderPath("Desktop")) "OpenLess Dock Settings.lnk") -ErrorAction SilentlyContinue
```

---

## 配置文件与 CLI 控制

配置位于 `%LOCALAPPDATA%\OpenLessDock\config.json`（修改文件自动热重载）：

```powershell
$dock = "$env:LOCALAPPDATA\OpenLessDock\OpenLessDock.exe"
& $dock                # 启动；若已在运行则唤起设置面板
& $dock --settings     # 打开设置窗口
& $dock --show         # 显示悬浮条
& $dock --hide         # 隐藏悬浮条
& $dock --toggle       # 切换显示 / 隐藏
& $dock --toggle-pill  # 切换底部任务栏药丸
& $dock --collapse     # 收起为贴边耳柄
& $dock --expand       # 展开悬浮条
& $dock --reload       # 热重载 config.json
& $dock --quit         # 优雅退出
```

关键字段（`schemaVersion: 4`）：`language`（`auto` / `zh-CN` / `en`）、`displayMode`（`always` / `auto`）、`voiceTriggerMode`（`toggle` / `hold`）、`orientation`（`vertical` / `horizontal`）、`sizePreset`（`compact` / `medium` / `large`）、`opacity`、`edgeSnap`、`idleDimEnabled`、`collapsed`、`showTaskbarToggle`。

---

## 各平台规划

| 平台 | 目录 | 状态 | 原生技术栈 |
| --- | --- | --- | --- |
| **Windows 10 / 11** | [`windows/`](windows/) | **已可用（`v0.1.0`）** | Win32 `WS_EX_NOACTIVATE` + `WM_POINTER` + `SendInput` + COM UIA3（内置 `csc.exe`，~110 KB） |
| **Android 8+ (API 26+)** | [`android/`](android/) | **已可用（Android 14 实测通过）** | Kotlin + Jetpack Compose + `TYPE_APPLICATION_OVERLAY` + `AccessibilityService` + 签名认证 OpenLess Intent 桥接 |
| **macOS 14+** | [`macos/`](macos/README.md) | 规划中 | Swift + AppKit `NSPanel`（`.nonactivatingPanel`）+ `NSStatusItem` + `CGEvent` + `AXUIElement` |
| **Linux** | *待建* | 规划中 | Wayland `wlr-layer-shell` / X11 + OpenLess Fcitx5 / 虚拟输入 |

---

## 常见问题

- **看不到悬浮条？** 如果屏幕边缘只剩一个小耳柄，点一下即可展开。如果已隐藏，点系统托盘里的 Dock 图标。使用「仅输入框」时先点记事本的编辑区，或通过桌面的 **OpenLess Dock Settings** 将「显示策略」改为「始终显示」。
- **退格、回车能用，听写却没反应？** 这两个按键可以独立工作。先启动 OpenLess，核对[麦克风权限和语音识别配置](https://github.com/Open-Less/openless/blob/beta/USAGE.zh.md#首次配置)，再回到记事本试一次。
- **只有某个应用不响应按键？** Windows 会阻止普通权限的 Dock 向以管理员身份运行的窗口发送按键。请先在普通权限的记事本中测试。

## 开源协议

与 [OpenLess](https://github.com/Open-Less/openless) 保持一致，采用 **[GNU AGPL-3.0](LICENSE)** 协议开源。
