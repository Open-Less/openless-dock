using System;
using System.Collections.Generic;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.Text;
using System.Web.Script.Serialization;

namespace OpenLessDock
{
    public sealed class DockConfig
    {
        public const int CurrentSchemaVersion = 4;

        public int SchemaVersion { get; set; }
        public string Language { get; set; }
        public bool Enabled { get; set; }
        public bool ShowVoice { get; set; }
        public bool ShowBackspace { get; set; }
        public bool ShowEnter { get; set; }
        public bool ShowUndo { get; set; }
        public bool ShowEdit { get; set; }
        public bool ShowSettingsButton { get; set; }
        public bool ShowTaskbarToggle { get; set; }
        public string Orientation { get; set; }
        public string SizePreset { get; set; }
        public string DisplayMode { get; set; }
        public string VoiceTriggerMode { get; set; }
        public int Opacity { get; set; }

        // Edge-snapping floating dock ergonomics
        public bool EdgeSnap { get; set; }
        public string AnchorEdge { get; set; }
        public double AnchorYRatio { get; set; }
        public double FreeXRatio { get; set; }
        public bool IdleDimEnabled { get; set; }
        public int IdleOpacity { get; set; }
        public int IdleSeconds { get; set; }
        public bool Collapsed { get; set; }

        public bool HasCustomPosition { get; set; }
        public int X { get; set; }
        public int Y { get; set; }

        public DockConfig()
        {
            SchemaVersion = CurrentSchemaVersion;
            Language = "auto";
            Enabled = true;
            ShowVoice = true;
            ShowBackspace = true;
            ShowEnter = true;
            ShowUndo = false;
            ShowEdit = false;
            ShowSettingsButton = true;
            ShowTaskbarToggle = false;
            Orientation = "vertical";
            SizePreset = "medium";
            DisplayMode = "always";
            VoiceTriggerMode = "toggle";
            Opacity = 90;

            EdgeSnap = true;
            AnchorEdge = "right";
            AnchorYRatio = 0.60;
            FreeXRatio = 0.96;
            IdleDimEnabled = true;
            IdleOpacity = 42;
            IdleSeconds = 4;
            Collapsed = false;

            HasCustomPosition = false;
            X = 0;
            Y = 0;
        }

        public DockConfig Clone()
        {
            var copy = new DockConfig();
            copy.SchemaVersion = SchemaVersion;
            copy.Language = Language;
            copy.Enabled = Enabled;
            copy.ShowVoice = ShowVoice;
            copy.ShowBackspace = ShowBackspace;
            copy.ShowEnter = ShowEnter;
            copy.ShowUndo = ShowUndo;
            copy.ShowEdit = ShowEdit;
            copy.ShowSettingsButton = ShowSettingsButton;
            copy.ShowTaskbarToggle = ShowTaskbarToggle;
            copy.Orientation = Orientation;
            copy.SizePreset = SizePreset;
            copy.DisplayMode = DisplayMode;
            copy.VoiceTriggerMode = VoiceTriggerMode;
            copy.Opacity = Opacity;

            copy.EdgeSnap = EdgeSnap;
            copy.AnchorEdge = AnchorEdge;
            copy.AnchorYRatio = AnchorYRatio;
            copy.FreeXRatio = FreeXRatio;
            copy.IdleDimEnabled = IdleDimEnabled;
            copy.IdleOpacity = IdleOpacity;
            copy.IdleSeconds = IdleSeconds;
            copy.Collapsed = Collapsed;

            copy.HasCustomPosition = HasCustomPosition;
            copy.X = X;
            copy.Y = Y;
            return copy;
        }

        public void Normalize()
        {
            Language = Strings.NormalizeLanguage(Language);
            if (Orientation != "horizontal" && Orientation != "vertical")
                Orientation = "vertical";
            if (SizePreset != "compact" && SizePreset != "medium" && SizePreset != "large")
                SizePreset = "medium";
            if (DisplayMode != "always" && DisplayMode != "auto")
                DisplayMode = "always";
            if (VoiceTriggerMode != "toggle" && VoiceTriggerMode != "hold")
                VoiceTriggerMode = "toggle";
            if (Opacity < 45) Opacity = 45;
            if (Opacity > 100) Opacity = 100;

            if (AnchorEdge != "left" && AnchorEdge != "right")
                AnchorEdge = "right";
            if (double.IsNaN(AnchorYRatio) || double.IsInfinity(AnchorYRatio))
                AnchorYRatio = 0.60;
            if (AnchorYRatio < 0.0) AnchorYRatio = 0.0;
            if (AnchorYRatio > 1.0) AnchorYRatio = 1.0;

            if (double.IsNaN(FreeXRatio) || double.IsInfinity(FreeXRatio))
                FreeXRatio = AnchorEdge == "left" ? 0.02 : 0.98;
            if (FreeXRatio < 0.0) FreeXRatio = 0.0;
            if (FreeXRatio > 1.0) FreeXRatio = 1.0;

            if (IdleOpacity < 20) IdleOpacity = 20;
            if (IdleOpacity > 85) IdleOpacity = 85;
            if (IdleSeconds < 2) IdleSeconds = 2;
            if (IdleSeconds > 15) IdleSeconds = 15;

            SchemaVersion = CurrentSchemaVersion;
        }

        public int EffectiveIdleOpacity()
        {
            int ceiling = Math.Max(22, Opacity - 22);
            return Math.Min(IdleOpacity, ceiling);
        }

        public bool HasAnyActionButton()
        {
            return ShowVoice || ShowBackspace || ShowEnter || ShowUndo || ShowEdit;
        }

        public int ButtonDip()
        {
            if (SizePreset == "compact") return 30;
            if (SizePreset == "large") return 40;
            return 34;
        }
    }

    public static class ConfigStore
    {
        public static string DataDir
        {
            get
            {
                return Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "OpenLessDock");
            }
        }

        public static string ConfigPath
        {
            get { return Path.Combine(DataDir, "config.json"); }
        }

        private static string LegacyTouchConfigPath
        {
            get
            {
                return Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "OpenLessTouch",
                    "config.json");
            }
        }

        public static DockConfig Load()
        {
            var cfg = new DockConfig();
            try
            {
                string sourcePath = ConfigPath;
                bool importedFromLegacy = false;

                if (!File.Exists(sourcePath))
                {
                    if (File.Exists(LegacyTouchConfigPath))
                    {
                        sourcePath = LegacyTouchConfigPath;
                        importedFromLegacy = true;
                    }
                    else
                    {
                        Save(cfg);
                        return cfg;
                    }
                }

                string raw = File.ReadAllText(sourcePath, Encoding.UTF8);
                var ser = new JavaScriptSerializer();
                var dict = ser.DeserializeObject(raw) as Dictionary<string, object>;
                if (dict == null) return cfg;

                int ver = ReadInt(dict, "schemaVersion", 1);
                cfg.Language = ReadString(dict, "language", cfg.Language);
                cfg.Enabled = ReadBool(dict, "enabled", cfg.Enabled);
                cfg.ShowVoice = ReadBool(dict, "showVoice", cfg.ShowVoice);
                cfg.ShowBackspace = ReadBool(dict, "showBackspace", cfg.ShowBackspace);
                cfg.ShowEnter = ReadBool(dict, "showEnter", cfg.ShowEnter);
                cfg.ShowUndo = ReadBool(dict, "showUndo", cfg.ShowUndo);
                cfg.ShowEdit = ReadBool(dict, "showEdit", cfg.ShowEdit);
                cfg.ShowSettingsButton = ReadBool(dict, "showSettingsButton", cfg.ShowSettingsButton);
                cfg.ShowTaskbarToggle = ReadBool(dict, "showTaskbarToggle", cfg.ShowTaskbarToggle);
                cfg.Orientation = ReadString(dict, "orientation", cfg.Orientation);
                cfg.SizePreset = ReadString(dict, "sizePreset", cfg.SizePreset);
                cfg.DisplayMode = ReadString(dict, "displayMode", cfg.DisplayMode);
                cfg.VoiceTriggerMode = ReadString(dict, "voiceTriggerMode", cfg.VoiceTriggerMode);
                cfg.Opacity = ReadInt(dict, "opacity", cfg.Opacity);

                cfg.EdgeSnap = ReadBool(dict, "edgeSnap", cfg.EdgeSnap);
                cfg.AnchorEdge = ReadString(dict, "anchorEdge", cfg.AnchorEdge);
                cfg.AnchorYRatio = ReadDouble(dict, "anchorYRatio", cfg.AnchorYRatio);
                cfg.FreeXRatio = ReadDouble(dict, "freeXRatio", cfg.FreeXRatio);
                cfg.IdleDimEnabled = ReadBool(dict, "idleDimEnabled", cfg.IdleDimEnabled);
                cfg.IdleOpacity = ReadInt(dict, "idleOpacity", cfg.IdleOpacity);
                cfg.IdleSeconds = ReadInt(dict, "idleSeconds", cfg.IdleSeconds);
                cfg.Collapsed = ReadBool(dict, "collapsed", cfg.Collapsed);

                cfg.HasCustomPosition = ReadBool(dict, "hasCustomPosition", cfg.HasCustomPosition);
                cfg.X = ReadInt(dict, "x", cfg.X);
                cfg.Y = ReadInt(dict, "y", cfg.Y);

                if (ver < DockConfig.CurrentSchemaVersion || importedFromLegacy)
                {
                    if (ver < 2)
                    {
                        cfg.Orientation = "vertical";
                        cfg.HasCustomPosition = false;
                    }
                    if (ver < 3 && cfg.HasCustomPosition)
                    {
                        Rectangle monBounds;
                        Rectangle workArea;
                        NativeInput.GetLiveMonitorRects(IntPtr.Zero, out monBounds, out workArea);
                        if (workArea.Width > 0 && workArea.Height > 0)
                        {
                            double xNorm = (cfg.X - workArea.Left) / (double)Math.Max(1, workArea.Width);
                            double yNorm = (cfg.Y - workArea.Top) / (double)Math.Max(1, workArea.Height);
                            cfg.AnchorEdge = xNorm < 0.5 ? "left" : "right";
                            cfg.FreeXRatio = Math.Max(0.0, Math.Min(1.0, xNorm));
                            cfg.AnchorYRatio = Math.Max(0.0, Math.Min(1.0, yNorm));
                        }
                    }
                    cfg.Normalize();
                    Save(cfg);
                    return cfg;
                }

                cfg.Normalize();
            }
            catch
            {
            }
            return cfg;
        }

        public static void Save(DockConfig cfg)
        {
            if (cfg == null) return;
            cfg.Normalize();
            try
            {
                if (!Directory.Exists(DataDir))
                    Directory.CreateDirectory(DataDir);

                var sb = new StringBuilder();
                sb.AppendLine("{");
                sb.AppendLine("  \"schemaVersion\": " + DockConfig.CurrentSchemaVersion + ",");
                sb.AppendLine("  \"language\": \"" + Escape(cfg.Language) + "\",");
                sb.AppendLine("  \"enabled\": " + BoolJson(cfg.Enabled) + ",");
                sb.AppendLine("  \"showVoice\": " + BoolJson(cfg.ShowVoice) + ",");
                sb.AppendLine("  \"showBackspace\": " + BoolJson(cfg.ShowBackspace) + ",");
                sb.AppendLine("  \"showEnter\": " + BoolJson(cfg.ShowEnter) + ",");
                sb.AppendLine("  \"showUndo\": " + BoolJson(cfg.ShowUndo) + ",");
                sb.AppendLine("  \"showEdit\": " + BoolJson(cfg.ShowEdit) + ",");
                sb.AppendLine("  \"showSettingsButton\": " + BoolJson(cfg.ShowSettingsButton) + ",");
                sb.AppendLine("  \"showTaskbarToggle\": " + BoolJson(cfg.ShowTaskbarToggle) + ",");
                sb.AppendLine("  \"orientation\": \"" + Escape(cfg.Orientation) + "\",");
                sb.AppendLine("  \"sizePreset\": \"" + Escape(cfg.SizePreset) + "\",");
                sb.AppendLine("  \"displayMode\": \"" + Escape(cfg.DisplayMode) + "\",");
                sb.AppendLine("  \"voiceTriggerMode\": \"" + Escape(cfg.VoiceTriggerMode) + "\",");
                sb.AppendLine("  \"opacity\": " + cfg.Opacity + ",");
                sb.AppendLine("  \"edgeSnap\": " + BoolJson(cfg.EdgeSnap) + ",");
                sb.AppendLine("  \"anchorEdge\": \"" + Escape(cfg.AnchorEdge) + "\",");
                sb.AppendLine("  \"anchorYRatio\": " + DoubleJson(cfg.AnchorYRatio) + ",");
                sb.AppendLine("  \"freeXRatio\": " + DoubleJson(cfg.FreeXRatio) + ",");
                sb.AppendLine("  \"idleDimEnabled\": " + BoolJson(cfg.IdleDimEnabled) + ",");
                sb.AppendLine("  \"idleOpacity\": " + cfg.IdleOpacity + ",");
                sb.AppendLine("  \"idleSeconds\": " + cfg.IdleSeconds + ",");
                sb.AppendLine("  \"collapsed\": " + BoolJson(cfg.Collapsed) + ",");
                sb.AppendLine("  \"hasCustomPosition\": " + BoolJson(cfg.HasCustomPosition) + ",");
                sb.AppendLine("  \"x\": " + cfg.X + ",");
                sb.AppendLine("  \"y\": " + cfg.Y);
                sb.AppendLine("}");

                string tmp = ConfigPath + ".tmp";
                File.WriteAllText(tmp, sb.ToString(), new UTF8Encoding(false));
                if (File.Exists(ConfigPath))
                    File.Delete(ConfigPath);
                File.Move(tmp, ConfigPath);
            }
            catch
            {
            }
        }

        private static string BoolJson(bool v) { return v ? "true" : "false"; }
        private static string DoubleJson(double v) { return v.ToString("0.####", CultureInfo.InvariantCulture); }
        private static string Escape(string s) { return s == null ? "" : s.Replace("\\", "\\\\").Replace("\"", "\\\""); }

        private static bool ReadBool(Dictionary<string, object> dict, string key, bool fallback)
        {
            object val;
            if (!dict.TryGetValue(key, out val) || val == null) return fallback;
            if (val is bool) return (bool)val;
            bool parsed;
            return bool.TryParse(val.ToString(), out parsed) ? parsed : fallback;
        }

        private static int ReadInt(Dictionary<string, object> dict, string key, int fallback)
        {
            object val;
            if (!dict.TryGetValue(key, out val) || val == null) return fallback;
            if (val is int) return (int)val;
            if (val is long) return (int)(long)val;
            if (val is double) return (int)Math.Round((double)val);
            int parsed;
            return int.TryParse(val.ToString(), out parsed) ? parsed : fallback;
        }

        private static double ReadDouble(Dictionary<string, object> dict, string key, double fallback)
        {
            object val;
            if (!dict.TryGetValue(key, out val) || val == null) return fallback;
            if (val is double) return (double)val;
            if (val is decimal) return (double)(decimal)val;
            if (val is int) return (int)val;
            if (val is long) return (long)val;
            double parsed;
            return double.TryParse(val.ToString(), NumberStyles.Float, CultureInfo.InvariantCulture, out parsed) ? parsed : fallback;
        }

        private static string ReadString(Dictionary<string, object> dict, string key, string fallback)
        {
            object val;
            if (!dict.TryGetValue(key, out val) || val == null) return fallback;
            return val.ToString();
        }
    }
}
