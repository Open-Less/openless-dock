using System;
using System.Collections.Generic;
using System.Globalization;

namespace OpenLessDock
{
    /// <summary>
    /// Built-in zero-dependency bilingual localization catalog (Simplified Chinese & English).
    /// Supports "auto" (follows Windows UI language), "zh-CN", and "en" with instant live switching.
    /// </summary>
    public static class Strings
    {
        private static string _preference = "auto";
        private static bool _isZh = DetectSystemZh();

        private static readonly Dictionary<string, string> Zh = new Dictionary<string, string>(StringComparer.Ordinal)
        {
            { "app.title", "OpenLess Dock" },
            { "app.settingsTitle", "OpenLess Dock · 悬浮设置" },
            { "app.trayTooltip", "OpenLess Dock v0.1.0" },
            { "app.headerTitle", "OpenLess Dock" },

            { "status.olRunning", "OpenLess 运行中" },
            { "status.olStopped", "OpenLess 未启动" },
            { "status.selVoiceOn", "选区语音已开" },
            { "status.selVoiceOff", "选区语音未开" },
            { "status.standaloneReady", "独立插件就绪" },

            { "menu.collapse", "收起为贴边悬浮耳" },
            { "menu.expand", "展开悬浮条" },
            { "menu.hideDock", "隐藏悬浮条（点右下角托盘可唤起）" },
            { "menu.showDock", "显示悬浮条" },
            { "menu.taskbarToggle", "底部任务栏快捷药丸（触屏）" },
            { "menu.settings", "悬浮条设置..." },
            { "menu.resetPos", "重置到默认位置" },
            { "menu.openOpenLess", "打开 OpenLess" },
            { "menu.quit", "退出 OpenLess Dock" },

            { "sec.buttons", "悬浮按钮" },
            { "sec.buttonsHint", "按住任意按钮可整排拖动" },
            { "sec.buttonsHintHold", "语音键专用于长按说话，拖其余键可移位" },
            { "sec.layout", "布局与显示" },
            { "sec.layoutHint", "修改实时生效" },

            { "btn.voice.title", "语音听写" },
            { "btn.voice.sub", "点按开始或停止 OpenLess 录音" },
            { "btn.voice.subToggle", "短按开始，再按停止并转写" },
            { "btn.voice.subHold", "按住说话，松手自动结束并转写" },
            { "btn.backspace.title", "退格" },
            { "btn.backspace.sub", "点按删一字，按住不动连续删除" },
            { "btn.enter.title", "回车" },
            { "btn.enter.sub", "直接发送消息或换行" },
            { "btn.undo.title", "撤回" },
            { "btn.undo.sub", "录音中取消本次，空闲时发送 Ctrl+Z" },
            { "btn.edit.title", "语音修改" },
            { "btn.edit.sub", "发送选区热键，触发 OpenLess 改写" },
            { "btn.handle.title", "底部设置入口" },
            { "btn.handle.sub", "悬浮条末尾保留三点入口，方便触屏调参" },

            { "lbl.orientation", "排列方向" },
            { "seg.vertical", "竖排" },
            { "seg.horizontal", "横排" },

            { "lbl.size", "按钮大小" },
            { "seg.compact", "紧凑" },
            { "seg.medium", "标准" },
            { "seg.large", "大号" },

            { "lbl.display", "显示策略" },
            { "seg.always", "始终显示" },
            { "seg.autoFocus", "仅输入框" },

            { "lbl.voiceTrigger", "语音触发" },
            { "seg.voiceToggle", "短按切换" },
            { "seg.voiceHold", "长按说话" },

            { "lbl.opacity", "不透明度" },

            { "lbl.edgeSnap", "贴边磁吸" },
            { "hint.edgeSnap", "松手贴近屏边，横竖屏自动跟随" },

            { "lbl.idleDim", "静置降透明" },
            { "hint.idleDim", "4 秒无操作自动变淡，轻触瞬间唤醒" },

            { "lbl.taskbar", "底部任务栏开关" },
            { "hint.taskbar", "可选 · 在底栏放一颗药丸，平板 1 步显隐" },

            { "lbl.language", "界面语言" },
            { "seg.langAuto", "跟随系统" },
            { "seg.langZh", "中文" },
            { "seg.langEn", "EN" },

            { "act.reset", "重置位置" },
            { "act.configDir", "配置目录" },
            { "act.openLess", "OpenLess" },
            { "act.done", "完成" },

            { "err.noExe", "未找到 OpenLess.exe，请先安装或启动 OpenLess。" },
            { "err.badHotkey", "无法映射选区热键：" }
        };

        private static readonly Dictionary<string, string> En = new Dictionary<string, string>(StringComparer.Ordinal)
        {
            { "app.title", "OpenLess Dock" },
            { "app.settingsTitle", "OpenLess Dock · Settings" },
            { "app.trayTooltip", "OpenLess Dock v0.1.0" },
            { "app.headerTitle", "OpenLess Dock" },

            { "status.olRunning", "OpenLess running" },
            { "status.olStopped", "OpenLess not running" },
            { "status.selVoiceOn", "Selection voice on" },
            { "status.selVoiceOff", "Selection voice off" },
            { "status.standaloneReady", "Standalone ready" },

            { "menu.collapse", "Collapse to edge ear" },
            { "menu.expand", "Expand dock" },
            { "menu.hideDock", "Hide dock (click tray icon to restore)" },
            { "menu.showDock", "Show dock" },
            { "menu.taskbarToggle", "Taskbar Toggle Pill (Touch)" },
            { "menu.settings", "Settings..." },
            { "menu.resetPos", "Reset position" },
            { "menu.openOpenLess", "Open OpenLess" },
            { "menu.quit", "Quit OpenLess Dock" },

            { "sec.buttons", "Dock Buttons" },
            { "sec.buttonsHint", "Drag any button to move the dock" },
            { "sec.buttonsHintHold", "Voice is hold-to-talk; drag other keys to move" },
            { "sec.layout", "Layout & Display" },
            { "sec.layoutHint", "Changes apply live" },

            { "btn.voice.title", "Voice Dictation" },
            { "btn.voice.sub", "Tap to start or stop OpenLess dictation" },
            { "btn.voice.subToggle", "Tap to start, tap again to stop" },
            { "btn.voice.subHold", "Hold to speak, release to transcribe" },
            { "btn.backspace.title", "Backspace" },
            { "btn.backspace.sub", "Tap to delete one char; hold to repeat" },
            { "btn.enter.title", "Enter" },
            { "btn.enter.sub", "Send message or insert newline" },
            { "btn.undo.title", "Undo" },
            { "btn.undo.sub", "Cancel active dictation, or send Ctrl+Z" },
            { "btn.edit.title", "Voice Polish" },
            { "btn.edit.sub", "Send selection voice hotkey to OpenLess" },
            { "btn.handle.title", "Settings Handle" },
            { "btn.handle.sub", "Show quiet three-dot handle on the dock" },

            { "lbl.orientation", "Orientation" },
            { "seg.vertical", "Vertical" },
            { "seg.horizontal", "Horizontal" },

            { "lbl.size", "Button Size" },
            { "seg.compact", "Compact" },
            { "seg.medium", "Medium" },
            { "seg.large", "Large" },

            { "lbl.display", "Visibility" },
            { "seg.always", "Always On" },
            { "seg.autoFocus", "Text Input" },

            { "lbl.voiceTrigger", "Voice Trigger" },
            { "seg.voiceToggle", "Tap Toggle" },
            { "seg.voiceHold", "Hold to Talk" },

            { "lbl.opacity", "Opacity" },

            { "lbl.edgeSnap", "Edge Snap" },
            { "hint.edgeSnap", "Snap to left/right bezel & follow rotation" },

            { "lbl.idleDim", "Idle Dim" },
            { "hint.idleDim", "Fade after 4s idle; wake instantly on touch" },

            { "lbl.taskbar", "Taskbar Toggle" },
            { "hint.taskbar", "Optional · 1-tap pill on taskbar for tablets" },

            { "lbl.language", "Language" },
            { "seg.langAuto", "Auto" },
            { "seg.langZh", "中文" },
            { "seg.langEn", "EN" },

            { "act.reset", "Reset Pos" },
            { "act.configDir", "Config Dir" },
            { "act.openLess", "OpenLess" },
            { "act.done", "Done" },

            { "err.noExe", "OpenLess.exe not found. Please install or launch OpenLess first." },
            { "err.badHotkey", "Unsupported selection hotkey: " }
        };

        public static bool IsChinese { get { return _isZh; } }
        public static string CurrentPreference { get { return _preference; } }

        public static void SetPreference(string preference)
        {
            string p = NormalizeLanguage(preference);
            _preference = p;
            if (p == "zh-CN") _isZh = true;
            else if (p == "en") _isZh = false;
            else _isZh = DetectSystemZh();
        }

        public static string NormalizeLanguage(string raw)
        {
            if (string.IsNullOrEmpty(raw)) return "auto";
            string s = raw.Trim().ToLowerInvariant();
            if (s == "zh" || s == "zh-cn" || s == "zh-hans" || s == "cn") return "zh-CN";
            if (s == "en" || s == "en-us" || s == "en-gb") return "en";
            return "auto";
        }

        public static string T(string key)
        {
            Dictionary<string, string> table = _isZh ? Zh : En;
            string val;
            if (table.TryGetValue(key, out val)) return val;
            if (En.TryGetValue(key, out val)) return val;
            return key;
        }

        public static string FontFamilyName()
        {
            return _isZh ? "Microsoft YaHei UI" : "Segoe UI";
        }

        private static bool DetectSystemZh()
        {
            try
            {
                string name = CultureInfo.CurrentUICulture.Name;
                return !string.IsNullOrEmpty(name) && name.StartsWith("zh", StringComparison.OrdinalIgnoreCase);
            }
            catch
            {
                return false;
            }
        }
    }
}
