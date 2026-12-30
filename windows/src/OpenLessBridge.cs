using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;

namespace OpenLessDock
{
    public enum DictationState
    {
        Idle,
        Recording,
        Processing
    }

    public sealed class OpenLessPreferencesSnapshot
    {
        public bool Found { get; set; }
        public bool SelectionVoiceEnabled { get; set; }
        public string SelectionPolishPrimary { get; set; }
        public string[] SelectionPolishModifiers { get; set; }
        public string OpenAppPrimary { get; set; }
        public string[] OpenAppModifiers { get; set; }
        public string PipelineMode { get; set; }

        public OpenLessPreferencesSnapshot()
        {
            Found = false;
            SelectionVoiceEnabled = false;
            SelectionPolishPrimary = "RightAlt";
            SelectionPolishModifiers = new string[0];
            OpenAppPrimary = "O";
            OpenAppModifiers = new string[] { "ctrl", "shift" };
            PipelineMode = "";
        }
    }

    public sealed class OpenLessBridge
    {
        private string _cachedExePath;
        private long _logOffset;
        private bool _logInitialized;
        private DictationState _state;
        private DateTime _stateChangedUtc;
        private string _lastLogPath;
        private bool _prevGpuiCapsuleVisible;
        private bool _capsuleSeenInSession;
        private long _walStampAtStateChange;

        public OpenLessBridge()
        {
            _state = DictationState.Idle;
            _stateChangedUtc = DateTime.UtcNow;
            _logOffset = 0;
            _logInitialized = false;
            _lastLogPath = GetLogPath();
            _prevGpuiCapsuleVisible = false;
            _capsuleSeenInSession = false;
            _walStampAtStateChange = ReadSqliteWriteStamp();
        }

        public DictationState State
        {
            get { return _state; }
        }

        public static string GetPreferencesPath()
        {
            return Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
                "OpenLess",
                "preferences.json");
        }

        public static string GetLogPath()
        {
            return Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "OpenLess",
                "Logs",
                "openless.log");
        }

        public bool IsOpenLessRunning()
        {
            try
            {
                return Process.GetProcessesByName("openless").Length > 0;
            }
            catch
            {
                return false;
            }
        }

        public string FindOpenLessExe()
        {
            if (!string.IsNullOrEmpty(_cachedExePath) && File.Exists(_cachedExePath))
                return _cachedExePath;

            try
            {
                var procs = Process.GetProcessesByName("openless");
                for (int i = 0; i < procs.Length; i++)
                {
                    try
                    {
                        string path = procs[i].MainModule.FileName;
                        if (!string.IsNullOrEmpty(path) && File.Exists(path))
                        {
                            _cachedExePath = path;
                            return path;
                        }
                    }
                    catch
                    {
                    }
                }
            }
            catch
            {
            }

            string pf = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
            string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            string[] candidates = new string[]
            {
                Path.Combine(pf, "OpenLess", "openless.exe"),
                Path.Combine(pf, "OpenLess", "OpenLess.exe"),
                Path.Combine(local, "OpenLess", "openless.exe"),
                Path.Combine(local, "OpenLess", "OpenLess.exe"),
                Path.Combine(local, "Programs", "OpenLess", "openless.exe"),
                Path.Combine(local, "Programs", "OpenLess", "OpenLess.exe")
            };

            for (int i = 0; i < candidates.Length; i++)
            {
                if (File.Exists(candidates[i]))
                {
                    _cachedExePath = candidates[i];
                    return _cachedExePath;
                }
            }
            return null;
        }

        public OpenLessPreferencesSnapshot ReadPreferences()
        {
            var snap = new OpenLessPreferencesSnapshot();
            try
            {
                string path = GetPreferencesPath();
                if (!File.Exists(path)) return snap;
                string raw = File.ReadAllText(path, Encoding.UTF8);
                var ser = new JavaScriptSerializer();
                ser.MaxJsonLength = 10 * 1024 * 1024;
                var dict = ser.DeserializeObject(raw) as Dictionary<string, object>;
                if (dict == null) return snap;

                snap.Found = true;
                object v;
                if (dict.TryGetValue("selectionVoiceEnabled", out v) && v is bool)
                    snap.SelectionVoiceEnabled = (bool)v;
                if (dict.TryGetValue("pipelineMode", out v) && v != null)
                    snap.PipelineMode = v.ToString();

                if (dict.TryGetValue("selectionPolishHotkey", out v))
                {
                    string p;
                    string[] mods;
                    if (ReadHotkeyDict(v as Dictionary<string, object>, out p, out mods))
                    {
                        snap.SelectionPolishPrimary = p;
                        snap.SelectionPolishModifiers = mods;
                    }
                }
                if (dict.TryGetValue("openAppHotkey", out v))
                {
                    string p;
                    string[] mods;
                    if (ReadHotkeyDict(v as Dictionary<string, object>, out p, out mods))
                    {
                        snap.OpenAppPrimary = p;
                        snap.OpenAppModifiers = mods;
                    }
                }
            }
            catch
            {
            }
            return snap;
        }

        private static bool ReadHotkeyDict(Dictionary<string, object> hk, out string primary, out string[] modifiers)
        {
            primary = null;
            modifiers = new string[0];
            if (hk == null) return false;

            object p;
            if (!hk.TryGetValue("primary", out p) || p == null || p.ToString().Length == 0)
                return false;
            primary = p.ToString();

            object modsObj;
            if (hk.TryGetValue("modifiers", out modsObj))
            {
                var arr = modsObj as object[];
                if (arr != null)
                {
                    var list = new List<string>();
                    for (int i = 0; i < arr.Length; i++)
                    {
                        if (arr[i] != null) list.Add(arr[i].ToString());
                    }
                    modifiers = list.ToArray();
                }
            }
            return true;
        }

        public bool ToggleDictation(out string error)
        {
            error = null;
            string exe = FindOpenLessExe();
            if (exe == null)
            {
                error = Strings.T("err.noExe");
                return false;
            }

            try
            {
                if (!IsOpenLessRunning())
                {
                    Process.Start(new ProcessStartInfo
                    {
                        FileName = exe,
                        UseShellExecute = true
                    });
                    Thread.Sleep(1100);
                }

                Process.Start(new ProcessStartInfo
                {
                    FileName = exe,
                    Arguments = "--toggle-dictation",
                    UseShellExecute = false,
                    CreateNoWindow = true
                });

                // Optimistic transition; GPUI window/SQLite + legacy log polling keep it authoritative.
                _walStampAtStateChange = ReadSqliteWriteStamp();
                if (_state == DictationState.Idle)
                {
                    _capsuleSeenInSession = HasVisibleGpuiCapsuleOverlay();
                    SetState(DictationState.Recording);
                }
                else if (_state == DictationState.Recording)
                {
                    _capsuleSeenInSession = HasVisibleGpuiCapsuleOverlay();
                    SetState(DictationState.Processing);
                }
                else if (_state == DictationState.Processing)
                {
                    _capsuleSeenInSession = HasVisibleGpuiCapsuleOverlay();
                    SetState(DictationState.Recording);
                }

                return true;
            }
            catch (Exception ex)
            {
                error = ex.Message;
                return false;
            }
        }

        public bool StartDictationForHold(out string error)
        {
            error = null;
            if (_state == DictationState.Recording)
                return true;
            return ToggleDictation(out error);
        }

        public bool StopDictationForHold(out string error)
        {
            error = null;
            if (_state != DictationState.Recording)
                return true;
            return ToggleDictation(out error);
        }

        public bool CancelActiveSession(out string error)
        {
            error = null;
            string exe = FindOpenLessExe();
            if (exe == null)
            {
                error = Strings.T("err.noExe");
                return false;
            }

            try
            {
                Process.Start(new ProcessStartInfo
                {
                    FileName = exe,
                    Arguments = "--cancel",
                    UseShellExecute = false,
                    CreateNoWindow = true
                });
                SetState(DictationState.Idle);
                return true;
            }
            catch (Exception ex)
            {
                error = ex.Message;
                return false;
            }
        }

        public bool TriggerSelectionEdit(out string error)
        {
            error = null;
            if (!IsOpenLessRunning())
            {
                string exe = FindOpenLessExe();
                if (exe == null)
                {
                    error = Strings.T("err.noExe");
                    return false;
                }
                Process.Start(new ProcessStartInfo { FileName = exe, UseShellExecute = true });
                Thread.Sleep(900);
            }

            var prefs = ReadPreferences();
            string primary = string.IsNullOrEmpty(prefs.SelectionPolishPrimary)
                ? "RightAlt"
                : prefs.SelectionPolishPrimary;

            bool ok = NativeInput.SendShortcutNames(primary, prefs.SelectionPolishModifiers);
            if (!ok)
            {
                error = Strings.T("err.badHotkey") + primary;
                return false;
            }
            return true;
        }

        public bool OpenMainWindow()
        {
            try
            {
                if (!IsOpenLessRunning())
                {
                    string exe = FindOpenLessExe();
                    if (exe == null) return false;
                    Process.Start(new ProcessStartInfo
                    {
                        FileName = exe,
                        UseShellExecute = true
                    });
                    return true;
                }

                // 1. Direct Win32 activation of existing OpenLess main window
                // (OpenLess skips show_main_window on relaunch when startMinimized=true!)
                IntPtr mainHwnd = FindOpenLessMainWindow();
                if (mainHwnd != IntPtr.Zero)
                {
                    NativeInput.BringWindowToFront(mainHwnd);
                    if (NativeInput.IsWindowVisible(mainHwnd))
                        return true;
                }

                // 2. Fallback: send configured openAppHotkey (default Ctrl+Shift+O)
                var prefs = ReadPreferences();
                if (!string.IsNullOrEmpty(prefs.OpenAppPrimary))
                {
                    NativeInput.SendShortcutNames(prefs.OpenAppPrimary, prefs.OpenAppModifiers);
                    Thread.Sleep(120);
                    mainHwnd = FindOpenLessMainWindow();
                    if (mainHwnd != IntPtr.Zero)
                    {
                        NativeInput.BringWindowToFront(mainHwnd);
                        return true;
                    }
                }

                // 3. Final fallback: launch exe directly
                string fallbackExe = FindOpenLessExe();
                if (fallbackExe != null)
                {
                    Process.Start(new ProcessStartInfo
                    {
                        FileName = fallbackExe,
                        UseShellExecute = true
                    });
                    return true;
                }
            }
            catch
            {
            }
            return false;
        }

        private IntPtr FindOpenLessMainWindow()
        {
            IntPtr visibleExact = IntPtr.Zero;
            IntPtr hiddenExact = IntPtr.Zero;
            try
            {
                var procs = Process.GetProcessesByName("openless");
                var pids = new HashSet<uint>();
                for (int i = 0; i < procs.Length; i++)
                    pids.Add((uint)procs[i].Id);
                if (pids.Count == 0) return IntPtr.Zero;

                NativeInput.EnumWindows(delegate(IntPtr hWnd, IntPtr lParam)
                {
                    uint pid;
                    NativeInput.GetWindowThreadProcessId(hWnd, out pid);
                    if (!pids.Contains(pid)) return true;

                    var sb = new StringBuilder(256);
                    int len = NativeInput.GetWindowTextW(hWnd, sb, sb.Capacity);
                    if (len <= 0) return true;
                    string title = sb.ToString();
                    if (string.Equals(title, "OpenLess", StringComparison.OrdinalIgnoreCase))
                    {
                        if (NativeInput.IsWindowVisible(hWnd))
                        {
                            visibleExact = hWnd;
                            return false;
                        }
                        if (hiddenExact == IntPtr.Zero)
                            hiddenExact = hWnd;
                    }
                    return true;
                }, IntPtr.Zero);
            }
            catch
            {
            }
            return visibleExact != IntPtr.Zero ? visibleExact : hiddenExact;
        }

        public bool PollLogState()
        {
            DictationState prev = _state;

            // 1. Legacy v2.0.4 (Tauri) incremental log watcher
            try
            {
                string path = _lastLogPath;
                if (File.Exists(path))
                {
                    using (var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete))
                    {
                        if (!_logInitialized)
                        {
                            _logOffset = fs.Length;
                            _logInitialized = true;
                        }
                        else
                        {
                            if (fs.Length < _logOffset)
                                _logOffset = 0;

                            if (fs.Length > _logOffset)
                            {
                                long toRead = fs.Length - _logOffset;
                                if (toRead > 65536)
                                {
                                    _logOffset = fs.Length - 65536;
                                    toRead = 65536;
                                }
                                fs.Seek(_logOffset, SeekOrigin.Begin);
                                byte[] buf = new byte[toRead];
                                int read = fs.Read(buf, 0, buf.Length);
                                _logOffset += read;

                                if (read > 0)
                                {
                                    string chunk = Encoding.UTF8.GetString(buf, 0, read);
                                    string[] lines = chunk.Split(new char[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries);
                                    for (int i = 0; i < lines.Length; i++)
                                        ParseLogLine(lines[i]);
                                }
                            }
                        }
                    }
                }
            }
            catch
            {
            }

            // 2. OpenLess v2.0.5+ (GPUI) live state sync: GPUI no longer writes openless.log on disk,
            //    so track its popup capsule overlay window + SQLite WAL commit timestamp in real time.
            SyncGpuiState();

            CheckStaleTimeout();
            return _state != prev;
        }

        private void SyncGpuiState()
        {
            bool hasGpuiHost;
            bool capsuleVisible = QueryGpuiWindowState(out hasGpuiHost);
            if (!hasGpuiHost)
            {
                _prevGpuiCapsuleVisible = false;
                return;
            }

            double elapsedSec = (DateTime.UtcNow - _stateChangedUtc).TotalSeconds;
            if (capsuleVisible)
                _capsuleSeenInSession = true;

            if (_state == DictationState.Idle)
            {
                // Rising edge: user triggered dictation via OpenLess keyboard hotkey
                if (!_prevGpuiCapsuleVisible && capsuleVisible)
                {
                    _walStampAtStateChange = ReadSqliteWriteStamp();
                    _capsuleSeenInSession = true;
                    SetState(DictationState.Recording);
                }
            }
            else if (_state == DictationState.Recording)
            {
                // Capsule dismissed (cancelled / Esc / silence / error)
                if (!capsuleVisible && (_capsuleSeenInSession || elapsedSec > 2.2))
                {
                    SetState(DictationState.Idle);
                }
            }
            else if (_state == DictationState.Processing)
            {
                // Authoritative completion: OpenLess commits the transcription to SQLite WAL on finish
                long curWal = ReadSqliteWriteStamp();
                if (curWal != 0 && curWal != _walStampAtStateChange)
                {
                    _walStampAtStateChange = curWal;
                    SetState(DictationState.Idle);
                }
                else if (!capsuleVisible && (_capsuleSeenInSession || elapsedSec > 1.0))
                {
                    // Capsule dismissed (Done / Cancel / Error / empty utterance)
                    SetState(DictationState.Idle);
                }
            }

            _prevGpuiCapsuleVisible = capsuleVisible;
        }

        private static bool HasVisibleGpuiCapsuleOverlay()
        {
            bool host;
            return QueryGpuiWindowState(out host);
        }

        private static bool QueryGpuiWindowState(out bool hasGpuiHost)
        {
            hasGpuiHost = false;
            bool capsuleVisible = false;
            try
            {
                var procs = Process.GetProcessesByName("openless");
                if (procs == null || procs.Length == 0) return false;

                var pids = new HashSet<uint>();
                for (int i = 0; i < procs.Length; i++)
                    pids.Add((uint)procs[i].Id);

                bool foundHost = false;
                bool foundCapsule = false;
                const int overlayMask = NativeInput.WS_EX_TOOLWINDOW | NativeInput.WS_EX_NOACTIVATE;

                NativeInput.EnumWindows(delegate(IntPtr hWnd, IntPtr lParam)
                {
                    uint pid;
                    NativeInput.GetWindowThreadProcessId(hWnd, out pid);
                    if (!pids.Contains(pid)) return true;

                    var cls = new StringBuilder(64);
                    if (NativeInput.GetClassNameW(hWnd, cls, cls.Capacity) <= 0) return true;
                    if (!string.Equals(cls.ToString(), "Zed::Window", StringComparison.Ordinal))
                        return true;

                    foundHost = true;
                    if (!NativeInput.IsWindowVisible(hWnd)) return true;

                    int ex = NativeInput.GetWindowLongW(hWnd, NativeInput.GWL_EXSTYLE);
                    if ((ex & overlayMask) != overlayMask) return true;

                    NativeInput.RECT rect;
                    if (NativeInput.GetWindowRect(hWnd, out rect) && (rect.Right - rect.Left) >= 200)
                    {
                        foundCapsule = true;
                        return false;
                    }
                    return true;
                }, IntPtr.Zero);

                hasGpuiHost = foundHost;
                capsuleVisible = foundCapsule;
            }
            catch
            {
            }
            return capsuleVisible;
        }

        private static long ReadSqliteWriteStamp()
        {
            try
            {
                string dir = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
                    "OpenLess");
                long stamp = 0;
                string wal = Path.Combine(dir, "openless.sqlite3-wal");
                if (File.Exists(wal))
                {
                    var fi = new FileInfo(wal);
                    stamp ^= fi.LastWriteTimeUtc.Ticks ^ (fi.Length << 17);
                }
                string db = Path.Combine(dir, "openless.sqlite3");
                if (File.Exists(db))
                {
                    var fi = new FileInfo(db);
                    stamp ^= (fi.LastWriteTimeUtc.Ticks << 1) ^ (fi.Length << 7);
                }
                return stamp;
            }
            catch
            {
                return 0;
            }
        }

        private void ParseLogLine(string line)
        {
            if (line.IndexOf("[dictation] start", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                SetState(DictationState.Recording);
                return;
            }
            if (line.IndexOf("[selection-voice] begin", StringComparison.OrdinalIgnoreCase) >= 0
                && line.IndexOf("failed", StringComparison.OrdinalIgnoreCase) < 0
                && line.IndexOf("refused", StringComparison.OrdinalIgnoreCase) < 0)
            {
                SetState(DictationState.Recording);
                return;
            }
            if (line.IndexOf("cpal Stream dropped", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("native decode begin", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                if (_state == DictationState.Recording)
                    SetState(DictationState.Processing);
                return;
            }
            if (line.IndexOf("phase=completed", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("status=Committed", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("outcome=Inserted", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("outcome=CopiedFallback", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("CancelDictation", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("cancelled", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("begin failed", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("begin refused", StringComparison.OrdinalIgnoreCase) >= 0
                || line.IndexOf("hotkey action failed", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                SetState(DictationState.Idle);
            }
        }

        private void CheckStaleTimeout()
        {
            if (_state == DictationState.Processing
                && (DateTime.UtcNow - _stateChangedUtc).TotalSeconds > 25)
            {
                SetState(DictationState.Idle);
            }
            else if (_state == DictationState.Recording && !IsOpenLessRunning())
            {
                SetState(DictationState.Idle);
            }
        }

        private void SetState(DictationState next)
        {
            if (_state != next)
            {
                _state = next;
                _stateChangedUtc = DateTime.UtcNow;
            }
        }
    }
}
