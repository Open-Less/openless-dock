using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Windows.Forms;
using Microsoft.Win32;

namespace OpenLessDock
{
    public enum DockButtonKind
    {
        Voice,
        Backspace,
        Enter,
        Undo,
        Edit,
        Collapse,
        Settings
    }

    internal sealed class DockButtonSlot
    {
        public DockButtonKind Kind;
        public Rectangle Bounds;
        public bool IsHandleSlot;
        public bool IsCollapseSlot;
    }

    public sealed class DockForm : Form
    {
        private readonly OpenLessBridge _bridge;
        private readonly NotifyIcon _tray;
        private readonly ToolStripMenuItem _menuToggleVisible;
        private readonly ToolStripMenuItem _menuToggleCollapse;
        private readonly ToolStripMenuItem _menuTaskbarToggle;
        private readonly ToolStripMenuItem _menuSettings;
        private readonly ToolStripMenuItem _menuResetPos;
        private readonly ToolStripMenuItem _menuOpenOpenLess;
        private readonly ToolStripMenuItem _menuQuit;
        private DateTime _lastTrayLeftClickUtc;
        private bool _trayPreClickEnabled;
        private readonly System.Windows.Forms.Timer _pollTimer;
        private readonly System.Windows.Forms.Timer _repeatTimer;
        private readonly System.Windows.Forms.Timer _voiceHoldTimer;
        private readonly System.Windows.Forms.Timer _voiceHoldStopDelayTimer;
        private readonly System.Windows.Forms.Timer _motionTimer;
        private float _dpiScale;
        private int _dragThresholdPx;

        private DockConfig _config;
        private List<DockButtonSlot> _slots;
        private SettingsForm _settingsForm;
        private readonly TaskbarAnchorForm _taskbarAnchor;

        private bool _pressed;
        private bool _dragging;
        private bool _repeatingBackspace;
        private bool _holdingVoice;
        private bool _voiceHoldCancelPending;
        private uint _activePointerId;
        private int _pressDragThresholdPx;
        private DateTime _holdStartedUtc;
        private DockButtonSlot _pressedSlot;
        private Point _pressScreen;
        private Point _pressFormLoc;
        private int _pulseStep;
        private DateTime _lastPulseUtc;
        private DateTime _keepVisibleUntil;
        private DateTime _lastEditableUtc;
        private DateTime _lastActivityUtc;
        private bool _forceHidden;
        private bool _suppressWatcher;
        private DateTime _lastExternalSaveUtc;

        // Live monitor geometry cache to detect orientation / taskbar / resolution changes reliably
        private Rectangle _lastMonBounds;
        private Rectangle _lastWorkArea;
        private bool _displayChangePending;

        // Z-order watchdog: keeps floating dock pinned above taskbar, browsers, and other topmost overlays
        private readonly uint _ownPid;
        private IntPtr _lastForegroundHwnd;
        private DateTime _lastTopMostCheckUtc;

        // Smooth 60fps magnetic snap & opacity fade animation state (auto-stops when settled -> 0% idle CPU)
        private bool _gliding;
        private Point _glideFrom;
        private Point _glideTo;
        private DateTime _glideStartUtc;
        private double _glideDurationMs;

        private float _currentOpacity;
        private float _targetOpacity;
        private Point _lastHoverLocal;

        // Cached per-pixel alpha bitmap so glide & opacity animations skip redundant GDI+ redraws
        private Bitmap _cachedBitmap;
        private bool _surfaceDirty;

        // Track pill divider geometry for the quiet utility footer
        private bool _hasDivider;
        private PointF _divA;
        private PointF _divB;

        public DockForm(DockConfig initialConfig, OpenLessBridge bridge)
        {
            _config = initialConfig.Clone();
            _config.Normalize();
            _bridge = bridge;
            _slots = new List<DockButtonSlot>();
            _dpiScale = NativeInput.GetSystemDpiScale();
            _dragThresholdPx = Math.Max(9, (int)Math.Round(10 * _dpiScale));
            _keepVisibleUntil = DateTime.MinValue;
            _lastEditableUtc = DateTime.MinValue;
            _lastActivityUtc = DateTime.UtcNow;
            _lastPulseUtc = DateTime.UtcNow;
            _lastExternalSaveUtc = DateTime.MinValue;
            _currentOpacity = _config.Opacity;
            _targetOpacity = _config.Opacity;
            _surfaceDirty = true;
            _lastHoverLocal = new Point(-9999, -9999);
            _ownPid = (uint)Process.GetCurrentProcess().Id;
            _lastForegroundHwnd = IntPtr.Zero;
            _lastTopMostCheckUtc = DateTime.MinValue;

            NativeInput.GetLivePrimaryMonitorRects(out _lastMonBounds, out _lastWorkArea);

            Text = "OpenLessDockWindow";
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            TopMost = true;
            StartPosition = FormStartPosition.Manual;
            DoubleBuffered = true;
            Cursor = Cursors.Hand;

            var menu = new ContextMenuStrip();
            _menuToggleCollapse = new ToolStripMenuItem("", null, delegate { ToggleCollapsed(); });
            _menuToggleVisible = new ToolStripMenuItem("", null, delegate { ToggleDockEnabled(); });
            _menuTaskbarToggle = new ToolStripMenuItem("", null, delegate { ToggleTaskbarPill(); });
            _menuSettings = new ToolStripMenuItem("", null, delegate { OpenSettings(); });
            _menuResetPos = new ToolStripMenuItem("", null, delegate { ResetPosition(); });
            _menuOpenOpenLess = new ToolStripMenuItem("", null, delegate { _bridge.OpenMainWindow(); });
            _menuQuit = new ToolStripMenuItem("", null, delegate { Close(); });
            menu.Items.Add(_menuToggleCollapse);
            menu.Items.Add(_menuToggleVisible);
            menu.Items.Add(_menuTaskbarToggle);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add(_menuSettings);
            menu.Items.Add(_menuResetPos);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add(_menuOpenOpenLess);
            menu.Items.Add(_menuQuit);
            ContextMenuStrip = menu;

            _taskbarAnchor = new TaskbarAnchorForm(
                delegate { ToggleDockEnabled(); },
                delegate { OpenSettings(); });

            _lastTrayLeftClickUtc = DateTime.MinValue;
            _trayPreClickEnabled = _config.Enabled;

            _tray = new NotifyIcon();
            _tray.Text = Strings.T("app.trayTooltip");
            _tray.Icon = BuildTrayIcon();
            _tray.ContextMenuStrip = menu;
            _tray.Visible = true;
            _tray.DoubleClick += delegate
            {
                // Reverse the first-click toggle if Windows fired MouseClick right before DoubleClick
                if ((DateTime.UtcNow - _lastTrayLeftClickUtc).TotalMilliseconds < 600 && _config.Enabled != _trayPreClickEnabled)
                {
                    _config.Enabled = _trayPreClickEnabled;
                    _forceHidden = false;
                    SaveConfigQuietly();
                    UpdateVisibilityAndRender();
                }
                OpenSettings();
            };
            _tray.MouseClick += delegate(object s, MouseEventArgs e)
            {
                if (e.Button == MouseButtons.Left)
                {
                    _trayPreClickEnabled = _config.Enabled && !_forceHidden;
                    _lastTrayLeftClickUtc = DateTime.UtcNow;
                    ToggleDockEnabled();
                }
            };

            _pollTimer = new System.Windows.Forms.Timer();
            _pollTimer.Interval = 220;
            _pollTimer.Tick += OnPollTick;
            _pollTimer.Start();

            _repeatTimer = new System.Windows.Forms.Timer();
            _repeatTimer.Interval = 420;
            _repeatTimer.Tick += OnBackspaceRepeatTick;

            _voiceHoldTimer = new System.Windows.Forms.Timer();
            _voiceHoldTimer.Interval = 135;
            _voiceHoldTimer.Tick += OnVoiceHoldTick;

            _voiceHoldStopDelayTimer = new System.Windows.Forms.Timer();
            _voiceHoldStopDelayTimer.Interval = 220;
            _voiceHoldStopDelayTimer.Tick += OnVoiceHoldStopDelayTick;

            _motionTimer = new System.Windows.Forms.Timer();
            _motionTimer.Interval = 16;
            _motionTimer.Tick += OnMotionTick;

            MouseDown += OnMouseDownDock;
            MouseMove += OnMouseMoveDock;
            MouseUp += OnMouseUpDock;
            MouseCaptureChanged += OnMouseCaptureChangedDock;

            SystemEvents.DisplaySettingsChanged += OnSystemDisplaySettingsChanged;
            SystemEvents.UserPreferenceChanged += OnSystemUserPreferenceChanged;

            RebuildLayout(false, false);
            _taskbarAnchor.SetEnabled(_config.ShowTaskbarToggle);
            UpdateVisibilityAndRender();
        }

        public DockConfig CurrentConfig
        {
            get { return _config.Clone(); }
        }

        public bool SuppressWatcher
        {
            get { return _suppressWatcher || (DateTime.UtcNow - _lastExternalSaveUtc).TotalMilliseconds < 600; }
        }

        protected override bool ShowWithoutActivation { get { return true; } }

        protected override CreateParams CreateParams
        {
            get
            {
                var cp = base.CreateParams;
                cp.ExStyle |= NativeInput.WS_EX_NOACTIVATE
                    | NativeInput.WS_EX_TOOLWINDOW
                    | NativeInput.WS_EX_TOPMOST
                    | NativeInput.WS_EX_LAYERED;
                return cp;
            }
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == NativeInput.WM_MOUSEACTIVATE)
            {
                m.Result = (IntPtr)NativeInput.MA_NOACTIVATE;
                return;
            }
            if (m.Msg == NativeInput.WM_TABLET_QUERYSYSTEMGESTURESTATUS)
            {
                int flags = NativeInput.TABLET_DISABLE_PRESSANDHOLD
                    | NativeInput.TABLET_DISABLE_PENTAPFEEDBACK
                    | NativeInput.TABLET_DISABLE_PENBARRELFEEDBACK
                    | NativeInput.TABLET_DISABLE_FLICKS;
                m.Result = (IntPtr)flags;
                return;
            }
            if (m.Msg == NativeInput.WM_POINTERDOWN
                || m.Msg == NativeInput.WM_POINTERUPDATE
                || m.Msg == NativeInput.WM_POINTERUP
                || m.Msg == NativeInput.WM_POINTERCAPTURECHANGED)
            {
                if (HandleTouchPointerMessage(ref m))
                    return;
            }
            if (m.Msg == NativeInput.WM_DISPLAYCHANGE
                || m.Msg == NativeInput.WM_SETTINGCHANGE
                || m.Msg == NativeInput.WM_DPICHANGED)
            {
                ScheduleDisplayReanchor();
            }
            base.WndProc(ref m);
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            _surfaceDirty = true;
            RenderLayered();
        }

        private void OnSystemDisplaySettingsChanged(object sender, EventArgs e)
        {
            ScheduleDisplayReanchor();
        }

        private void OnSystemUserPreferenceChanged(object sender, UserPreferenceChangedEventArgs e)
        {
            if (e.Category == UserPreferenceCategory.Desktop || e.Category == UserPreferenceCategory.Window)
                ScheduleDisplayReanchor();
        }

        private void ScheduleDisplayReanchor()
        {
            if (IsDisposed || !IsHandleCreated) return;
            if (_displayChangePending) return;
            _displayChangePending = true;
            try
            {
                BeginInvoke(new Action(delegate
                {
                    _displayChangePending = false;
                    if (!IsDisposed)
                        HandleDisplayGeometryChanged(true);
                }));
            }
            catch
            {
                _displayChangePending = false;
            }
        }

        private void HandleDisplayGeometryChanged(bool forceReanchor)
        {
            Rectangle monBounds;
            Rectangle workArea;
            NativeInput.GetLivePrimaryMonitorRects(out monBounds, out workArea);

            float newDpi = NativeInput.GetSystemDpiScale();
            bool dpiChanged = Math.Abs(newDpi - _dpiScale) > 0.01f;
            bool rectChanged = monBounds != _lastMonBounds || workArea != _lastWorkArea;

            if (!forceReanchor && !dpiChanged && !rectChanged)
                return;

            _lastMonBounds = monBounds;
            _lastWorkArea = workArea;

            if (dpiChanged)
            {
                _dpiScale = newDpi;
                _dragThresholdPx = Math.Max(9, (int)Math.Round(10 * _dpiScale));
            }

            _gliding = false;
            if (dpiChanged)
            {
                RebuildLayout(false, false);
            }
            else
            {
                Point target = ComputeAnchoredLocation(Size, workArea);
                Location = target;
                _config.X = target.X;
                _config.Y = target.Y;
                _surfaceDirty = true;
            }

            if (_taskbarAnchor != null && !_taskbarAnchor.IsDisposed)
                _taskbarAnchor.HandleDisplayGeometryChanged();

            if (Visible)
            {
                RenderLayered();
                NativeInput.EnsureTopMost(Handle);
            }
        }

        public void HandleExternalCommand(string command)
        {
            if (InvokeRequired)
            {
                BeginInvoke(new Action<string>(HandleExternalCommand), command);
                return;
            }

            string cmd = (command ?? "").Trim().ToLowerInvariant();
            if (cmd == "settings") OpenSettings();
            else if (cmd == "show")
            {
                _forceHidden = false;
                if (!_config.Enabled) { _config.Enabled = true; SaveConfigQuietly(); }
                WakeFromIdle();
                _keepVisibleUntil = DateTime.UtcNow.AddSeconds(5);
                UpdateVisibilityAndRender();
            }
            else if (cmd == "hide") { _forceHidden = true; UpdateVisibilityAndRender(); }
            else if (cmd == "toggle") ToggleDockEnabled();
            else if (cmd == "toggle-pill") ToggleTaskbarPill();
            else if (cmd == "show-pill") SetTaskbarPill(true);
            else if (cmd == "hide-pill") SetTaskbarPill(false);
            else if (cmd == "collapse") SetCollapsed(true, true);
            else if (cmd == "expand") SetCollapsed(false, true);
            else if (cmd == "reload") ReloadConfigFromDisk();
            else if (cmd == "quit") Close();
        }

        public void ReloadConfigFromDisk()
        {
            if (InvokeRequired)
            {
                BeginInvoke(new Action(ReloadConfigFromDisk));
                return;
            }
            if (SuppressWatcher) return;
            ApplyConfig(ConfigStore.Load(), false);
        }

        public void ApplyConfig(DockConfig next, bool saveToDisk)
        {
            if (next == null) return;
            string prevDisplayMode = _config != null ? _config.DisplayMode : "always";
            _config = next.Clone();
            _config.Normalize();
            Strings.SetPreference(_config.Language);
            _forceHidden = false;

            if (prevDisplayMode != "auto" && _config.DisplayMode == "auto")
            {
                _lastEditableUtc = DateTime.MinValue;
                _keepVisibleUntil = DateTime.MinValue;
            }

            if (saveToDisk) SaveConfigQuietly();

            WakeFromIdle();
            RebuildLayout(false, false);
            _taskbarAnchor.SetEnabled(_config.ShowTaskbarToggle);
            UpdateVisibilityAndRender();
            if (!saveToDisk && _settingsForm != null && !_settingsForm.IsDisposed)
                _settingsForm.SyncFromConfig(_config);
        }

        public void ToggleTaskbarPill()
        {
            SetTaskbarPill(!_config.ShowTaskbarToggle);
        }

        public void SetTaskbarPill(bool enabled)
        {
            if (_config.ShowTaskbarToggle == enabled)
            {
                _taskbarAnchor.SetEnabled(enabled);
                return;
            }
            _config.ShowTaskbarToggle = enabled;
            SaveConfigQuietly();
            _taskbarAnchor.SetEnabled(enabled);
            UpdateVisibilityAndRender();
            if (_settingsForm != null && !_settingsForm.IsDisposed)
                _settingsForm.SyncFromConfig(_config);
        }

        public void ResetPosition()
        {
            _config.HasCustomPosition = false;
            _config.AnchorEdge = "right";
            _config.AnchorYRatio = 0.62;
            _config.FreeXRatio = 0.96;
            _config.Collapsed = false;
            WakeFromIdle();
            RebuildLayout(true, false);
            SaveConfigQuietly();
            UpdateVisibilityAndRender();
        }

        public void OpenSettings()
        {
            WakeFromIdle();
            if (_settingsForm != null && !_settingsForm.IsDisposed)
            {
                _settingsForm.SyncFromConfig(_config);
                if (_settingsForm.WindowState == FormWindowState.Minimized)
                    _settingsForm.WindowState = FormWindowState.Normal;
                NativeInput.BringWindowToFront(_settingsForm.Handle);
                return;
            }

            _settingsForm = new SettingsForm(_config, _bridge, this);
            _settingsForm.Show();
            NativeInput.BringWindowToFront(_settingsForm.Handle);
        }

        public void ToggleDockEnabled()
        {
            if (!_config.Enabled || _forceHidden)
            {
                _config.Enabled = true;
                _forceHidden = false;
                WakeFromIdle();
                _keepVisibleUntil = DateTime.UtcNow.AddSeconds(5);
            }
            else
            {
                _config.Enabled = false;
            }
            SaveConfigQuietly();
            UpdateVisibilityAndRender();
            if (_settingsForm != null && !_settingsForm.IsDisposed)
                _settingsForm.SyncFromConfig(_config);
        }

        public void ToggleCollapsed()
        {
            SetCollapsed(!_config.Collapsed, true);
        }

        public void SetCollapsed(bool collapsed, bool animate)
        {
            if (_config.Collapsed == collapsed && !animate)
                return;

            _config.Collapsed = collapsed;
            if (!_config.Enabled || _forceHidden)
            {
                _config.Enabled = true;
                _forceHidden = false;
            }

            WakeFromIdle();
            _keepVisibleUntil = DateTime.UtcNow.AddSeconds(6);
            SaveConfigQuietly();
            RebuildLayout(false, animate);
            UpdateVisibilityAndRender();
            if (_settingsForm != null && !_settingsForm.IsDisposed)
                _settingsForm.SyncFromConfig(_config);
        }

        private void SaveConfigQuietly()
        {
            _suppressWatcher = true;
            try
            {
                ConfigStore.Save(_config);
                _lastExternalSaveUtc = DateTime.UtcNow;
            }
            finally
            {
                _suppressWatcher = false;
            }
        }

        private int S(float dip)
        {
            return Math.Max(1, (int)Math.Round(dip * _dpiScale));
        }

        private void WakeFromIdle()
        {
            _lastActivityUtc = DateTime.UtcNow;
            _targetOpacity = _config.Opacity;
            if (Math.Abs(_currentOpacity - _targetOpacity) > 0.5f)
            {
                _currentOpacity = _targetOpacity;
                if (Visible && IsHandleCreated)
                    PushLayeredOnly();
            }
        }

        private void StartGlide(Point from, Point to, double durationMs)
        {
            if (from == to)
            {
                _gliding = false;
                Location = to;
                return;
            }
            _glideFrom = from;
            _glideTo = to;
            _glideStartUtc = DateTime.UtcNow;
            _glideDurationMs = Math.Max(60.0, durationMs);
            _gliding = true;
            Location = from;
            EnsureMotionTimerRunning();
        }

        private void EnsureMotionTimerRunning()
        {
            if (!_motionTimer.Enabled)
                _motionTimer.Start();
        }

        private void RebuildLayout(bool useDefaultAnchor, bool animateTransition)
        {
            Rectangle monBounds;
            Rectangle workArea;
            NativeInput.GetLivePrimaryMonitorRects(out monBounds, out workArea);
            _lastMonBounds = monBounds;
            _lastWorkArea = workArea;

            if (useDefaultAnchor)
            {
                _config.AnchorEdge = "right";
                _config.AnchorYRatio = 0.62;
                _config.FreeXRatio = 0.96;
            }

            _slots.Clear();
            _hasDivider = false;

            int width;
            int height;

            if (_config.Collapsed)
            {
                // Sleek flush-to-bezel floating ear (24dp x 56dp): unobtrusive, effortless thumb target
                width = S(24);
                height = S(56);
            }
            else
            {
                var actions = new List<DockButtonKind>();
                if (_config.ShowVoice) actions.Add(DockButtonKind.Voice);
                if (_config.ShowBackspace) actions.Add(DockButtonKind.Backspace);
                if (_config.ShowEnter) actions.Add(DockButtonKind.Enter);
                if (_config.ShowUndo) actions.Add(DockButtonKind.Undo);
                if (_config.ShowEdit) actions.Add(DockButtonKind.Edit);

                bool hasSettings = _config.ShowSettingsButton || actions.Count == 0;
                bool hasCollapse = actions.Count > 0;
                bool vertical = _config.Orientation == "vertical";

                int btn = S(_config.ButtonDip());
                int gap = S(5);
                int pad = S(5);
                int margin = S(1);
                int collapseLen = S(21);
                int handleLen = actions.Count > 0 ? S(20) : btn;
                int utilGap = (hasCollapse && hasSettings) ? S(2) : 0;
                int dividerSpace = actions.Count > 0 && (hasCollapse || hasSettings) ? S(8) : 0;

                int mainSpan = pad * 2;
                for (int i = 0; i < actions.Count; i++)
                {
                    mainSpan += btn;
                    if (i > 0) mainSpan += gap;
                }
                if (hasCollapse || hasSettings)
                {
                    mainSpan += dividerSpace;
                    if (hasCollapse) mainSpan += collapseLen;
                    mainSpan += utilGap;
                    if (hasSettings) mainSpan += handleLen;
                }

                int crossSpan = btn + pad * 2;
                width = (vertical ? crossSpan : mainSpan) + margin * 2;
                height = (vertical ? mainSpan : crossSpan) + margin * 2;

                int cursor = margin + pad;
                for (int i = 0; i < actions.Count; i++)
                {
                    Rectangle rect = vertical
                        ? new Rectangle(margin + pad, cursor, btn, btn)
                        : new Rectangle(cursor, margin + pad, btn, btn);

                    _slots.Add(new DockButtonSlot
                    {
                        Kind = actions[i],
                        Bounds = rect,
                        IsHandleSlot = false,
                        IsCollapseSlot = false
                    });
                    cursor += btn;
                    if (i < actions.Count - 1) cursor += gap;
                }

                if (hasCollapse || hasSettings)
                {
                    if (actions.Count > 0)
                    {
                        int divPos = cursor + dividerSpace / 2;
                        int inset = S(8);
                        _hasDivider = true;
                        if (vertical)
                        {
                            _divA = new PointF(margin + pad + inset, divPos);
                            _divB = new PointF(width - margin - pad - inset, divPos);
                        }
                        else
                        {
                            _divA = new PointF(divPos, margin + pad + inset);
                            _divB = new PointF(divPos, height - margin - pad - inset);
                        }
                        cursor += dividerSpace;
                    }

                    if (hasCollapse)
                    {
                        Rectangle cRect = vertical
                            ? new Rectangle(margin + pad, cursor, btn, collapseLen)
                            : new Rectangle(cursor, margin + pad, collapseLen, btn);

                        _slots.Add(new DockButtonSlot
                        {
                            Kind = DockButtonKind.Collapse,
                            Bounds = cRect,
                            IsHandleSlot = false,
                            IsCollapseSlot = true
                        });
                        cursor += collapseLen + utilGap;
                    }

                    if (hasSettings)
                    {
                        Rectangle hRect = vertical
                            ? new Rectangle(margin + pad, cursor, btn, handleLen)
                            : new Rectangle(cursor, margin + pad, handleLen, btn);

                        _slots.Add(new DockButtonSlot
                        {
                            Kind = DockButtonKind.Settings,
                            Bounds = hRect,
                            IsHandleSlot = actions.Count > 0,
                            IsCollapseSlot = false
                        });
                    }
                }
            }

            Size newSize = new Size(width, height);
            Size = newSize;
            _surfaceDirty = true;

            Point target = ComputeAnchoredLocation(newSize, workArea);
            _config.X = target.X;
            _config.Y = target.Y;

            if (animateTransition && Visible)
            {
                bool right = _config.AnchorEdge != "left";
                int slideOffset = S(14);
                Point startPt = _config.Collapsed
                    ? new Point(right ? target.X - slideOffset : target.X + slideOffset, target.Y)
                    : new Point(right ? target.X + slideOffset : target.X - slideOffset, target.Y);
                StartGlide(startPt, target, 165.0);
            }
            else
            {
                _gliding = false;
                Location = target;
            }
        }

        private Point ComputeAnchoredLocation(Size sz, Rectangle work)
        {
            int maxY = Math.Max(0, work.Height - sz.Height);
            int y = work.Top + (int)Math.Round(maxY * Clamp01(_config.AnchorYRatio));
            y = Math.Max(work.Top, Math.Min(work.Bottom - sz.Height, y));

            int x;
            if (_config.Collapsed)
            {
                // Flush directly against screen bezel (0px gap)
                x = _config.AnchorEdge == "left" ? work.Left : (work.Right - sz.Width);
            }
            else if (_config.EdgeSnap)
            {
                int edgeMargin = S(10);
                x = _config.AnchorEdge == "left"
                    ? (work.Left + edgeMargin)
                    : (work.Right - sz.Width - edgeMargin);
            }
            else
            {
                int maxX = Math.Max(0, work.Width - sz.Width);
                x = work.Left + (int)Math.Round(maxX * Clamp01(_config.FreeXRatio));
            }

            x = Math.Max(work.Left, Math.Min(work.Right - sz.Width, x));
            return new Point(x, y);
        }

        private void RecordAnchorFromLocation(Point pt, Rectangle work)
        {
            int availX = Math.Max(1, work.Width - Width);
            int availY = Math.Max(1, work.Height - Height);
            double centerX = pt.X + Width / 2.0;

            _config.AnchorEdge = centerX < (work.Left + work.Width / 2.0) ? "left" : "right";
            _config.AnchorYRatio = Clamp01((pt.Y - work.Top) / (double)availY);
            _config.FreeXRatio = Clamp01((pt.X - work.Left) / (double)availX);
            _config.HasCustomPosition = true;
            _config.X = pt.X;
            _config.Y = pt.Y;
        }

        private static double Clamp01(double v)
        {
            if (double.IsNaN(v) || double.IsInfinity(v)) return 0.5;
            if (v < 0.0) return 0.0;
            if (v > 1.0) return 1.0;
            return v;
        }

        private Point ClampForDrag(Point pt, Rectangle work, int horizontalBezelSlack)
        {
            int minX = work.Left - horizontalBezelSlack;
            int maxX = work.Right - Width + horizontalBezelSlack;
            int x = Math.Max(minX, Math.Min(maxX, pt.X));
            int y = Math.Max(work.Top, Math.Min(work.Bottom - Height, pt.Y));
            return new Point(x, y);
        }

        private void OnPollTick(object sender, EventArgs e)
        {
            // Belt-and-suspenders live Win32 display/work-area check (catches late rotation & tablet taskbar transitions)
            Rectangle monBounds;
            Rectangle workArea;
            NativeInput.GetLivePrimaryMonitorRects(out monBounds, out workArea);
            if (monBounds != _lastMonBounds || workArea != _lastWorkArea)
            {
                HandleDisplayGeometryChanged(true);
            }

            if (_bridge.PollLogState())
            {
                _surfaceDirty = true;
                if (_bridge.State == DictationState.Recording || _bridge.State == DictationState.Processing)
                {
                    WakeFromIdle();
                    _keepVisibleUntil = DateTime.UtcNow.AddSeconds(8);
                    EnsureMotionTimerRunning();
                }
                RenderLayered();
            }

            // Evaluate idle auto-dim state
            bool settingsOpen = _settingsForm != null && !_settingsForm.IsDisposed && _settingsForm.Visible;
            bool allowIdleDim = _config.IdleDimEnabled
                && Visible
                && !_pressed
                && !_gliding
                && !settingsOpen
                && _bridge.State == DictationState.Idle;

            float desiredOpacity = _config.Opacity;
            if (allowIdleDim && (DateTime.UtcNow - _lastActivityUtc).TotalSeconds >= _config.IdleSeconds)
            {
                desiredOpacity = _config.EffectiveIdleOpacity();
            }

            if (Math.Abs(desiredOpacity - _targetOpacity) > 0.5f)
            {
                _targetOpacity = desiredOpacity;
                EnsureMotionTimerRunning();
            }

            if (!_pressed && _config.Enabled && !_forceHidden && _config.DisplayMode == "auto")
                RefreshAutoFocusVisibility();

            // Z-order watchdog: re-pin on top whenever foreground app switches or another topmost overlay slips above us
            EnforceTopMostIfNeeded();
        }

        private void EnforceTopMostIfNeeded()
        {
            if (!Visible || !IsHandleCreated) return;
            if (ContextMenuStrip != null && ContextMenuStrip.Visible) return;

            IntPtr fg = NativeInput.GetForegroundWindow();
            bool settingsActive = _settingsForm != null && !_settingsForm.IsDisposed && _settingsForm.Visible && fg == _settingsForm.Handle;
            if (settingsActive) return;

            bool fgChanged = fg != IntPtr.Zero && fg != _lastForegroundHwnd;
            if (fg != IntPtr.Zero)
                _lastForegroundHwnd = fg;

            DateTime now = DateTime.UtcNow;
            bool periodicDue = (now - _lastTopMostCheckUtc).TotalMilliseconds >= 950.0;

            if (fgChanged || periodicDue)
            {
                _lastTopMostCheckUtc = now;
                if (fgChanged || NativeInput.IsWindowCoveredByOtherTopMost(Handle, _ownPid))
                {
                    NativeInput.EnsureTopMost(Handle);
                }
            }
        }

        private void OnMotionTick(object sender, EventArgs e)
        {
            bool stillActive = false;
            bool needsPush = false;
            DateTime now = DateTime.UtcNow;

            if (_gliding)
            {
                double elapsed = (now - _glideStartUtc).TotalMilliseconds;
                double u = Math.Max(0.0, Math.Min(1.0, elapsed / _glideDurationMs));
                // Smooth ease-out cubic
                double inv = 1.0 - u;
                double ease = 1.0 - inv * inv * inv;

                int nx = _glideFrom.X + (int)Math.Round((_glideTo.X - _glideFrom.X) * ease);
                int ny = _glideFrom.Y + (int)Math.Round((_glideTo.Y - _glideFrom.Y) * ease);
                Point nextLoc = new Point(nx, ny);
                if (nextLoc != Location)
                {
                    Location = nextLoc;
                    needsPush = true;
                }

                if (u >= 1.0)
                {
                    _gliding = false;
                    if (Location != _glideTo)
                    {
                        Location = _glideTo;
                        needsPush = true;
                    }
                }
                else
                {
                    stillActive = true;
                }
            }

            float diff = _targetOpacity - _currentOpacity;
            if (Math.Abs(diff) > 0.4f)
            {
                // ~320ms soft fade down, instant snappy fade up
                float step = diff < 0 ? Math.Max(diff, -2.8f) : Math.Min(diff, 8.5f);
                _currentOpacity += step;
                if (Math.Abs(_targetOpacity - _currentOpacity) <= 0.6f)
                    _currentOpacity = _targetOpacity;
                else
                    stillActive = true;
                needsPush = true;
            }

            if (_bridge.State == DictationState.Recording || _bridge.State == DictationState.Processing)
            {
                stillActive = true;
                if ((now - _lastPulseUtc).TotalMilliseconds >= 105.0)
                {
                    _lastPulseUtc = now;
                    _pulseStep = (_pulseStep + 1) % 16;
                    _surfaceDirty = true;
                    needsPush = true;
                }
            }

            if (needsPush && Visible && IsHandleCreated)
            {
                if (_surfaceDirty)
                    RenderLayered();
                else
                    PushLayeredOnly();
            }

            if (!stillActive)
                _motionTimer.Stop();
        }

        private void RefreshAutoFocusVisibility()
        {
            bool settingsFocused = _settingsForm != null
                && !_settingsForm.IsDisposed
                && _settingsForm.Visible
                && NativeInput.GetForegroundWindow() == _settingsForm.Handle;
            bool menuOpen = ContextMenuStrip != null && ContextMenuStrip.Visible;
            bool shouldShow = settingsFocused || menuOpen;

            if (!shouldShow)
            {
                Rectangle anchorRect;
                if (FocusDetector.IsEditableFocused(_ownPid, out anchorRect))
                {
                    _lastEditableUtc = DateTime.UtcNow;
                    shouldShow = true;
                    if (!_config.EdgeSnap && !_config.HasCustomPosition && anchorRect.Width > 0 && anchorRect.Height > 0)
                        PlaceNearAnchor(anchorRect);
                }
            }

            // Brief grace period prevents flicker during web/Electron internal focus handoffs
            if (!shouldShow && _lastEditableUtc != DateTime.MinValue && (DateTime.UtcNow - _lastEditableUtc).TotalMilliseconds < 450)
                shouldShow = true;

            if (_bridge.State != DictationState.Idle || DateTime.UtcNow < _keepVisibleUntil)
                shouldShow = true;

            if (shouldShow)
            {
                if (!Visible)
                {
                    WakeFromIdle();
                    Show();
                    RenderLayered();
                    NativeInput.EnsureTopMost(Handle);
                }
            }
            else if (Visible)
            {
                Hide();
            }
        }

        private void PlaceNearAnchor(Rectangle anchor)
        {
            Rectangle monBounds;
            Rectangle area;
            NativeInput.GetLiveMonitorRectsAtPoint(Cursor.Position, out monBounds, out area);
            int gap = S(10);
            int x = anchor.Right + gap;
            int y = anchor.Top + Math.Max(0, (anchor.Height - Height) / 2);
            if (x + Width > area.Right) x = anchor.Right - Width;
            if (x < area.Left) x = area.Left + gap;
            if (y + Height > area.Bottom) y = area.Bottom - Height - gap;
            if (y < area.Top) y = area.Top + gap;
            Location = new Point(x, y);
        }

        private void RefreshLocalizedChrome(bool active)
        {
            _tray.Text = Strings.T("app.trayTooltip");
            _menuToggleCollapse.Text = _config.Collapsed ? Strings.T("menu.expand") : Strings.T("menu.collapse");
            _menuToggleVisible.Text = active ? Strings.T("menu.hideDock") : Strings.T("menu.showDock");
            _menuTaskbarToggle.Text = Strings.T("menu.taskbarToggle");
            _menuTaskbarToggle.Checked = _config.ShowTaskbarToggle;
            _menuSettings.Text = Strings.T("menu.settings");
            _menuResetPos.Text = Strings.T("menu.resetPos");
            _menuOpenOpenLess.Text = Strings.T("menu.openOpenLess");
            _menuQuit.Text = Strings.T("menu.quit");
        }

        private void UpdateVisibilityAndRender()
        {
            bool active = _config.Enabled && !_forceHidden && (_config.HasAnyActionButton() || _config.ShowSettingsButton);
            RefreshLocalizedChrome(active);
            _taskbarAnchor.SyncDockVisible(active);

            if (!active)
            {
                if (Visible) Hide();
                return;
            }

            if (_config.DisplayMode == "always" || _bridge.State != DictationState.Idle || DateTime.UtcNow < _keepVisibleUntil)
            {
                if (!Visible) Show();
                RenderLayered();
                NativeInput.EnsureTopMost(Handle);
            }
            else
            {
                RefreshAutoFocusVisibility();
            }
        }

        private DockButtonSlot HitTestButton(Point localPt)
        {
            for (int i = 0; i < _slots.Count; i++)
            {
                Rectangle r = _slots[i].Bounds;
                r.Inflate(S(2), S(2));
                if (r.Contains(localPt))
                    return _slots[i];
            }
            return null;
        }

        private static Point PointerScreenPoint(IntPtr lParam)
        {
            long lp = lParam.ToInt64();
            int x = (short)(lp & 0xFFFF);
            int y = (short)((lp >> 16) & 0xFFFF);
            return new Point(x, y);
        }

        private bool HandleTouchPointerMessage(ref Message m)
        {
            uint pid = (uint)(m.WParam.ToInt64() & 0xFFFF);
            int pType;
            if (!NativeInput.GetPointerType(pid, out pType))
                return false;
            if (pType != NativeInput.PT_TOUCH && pType != NativeInput.PT_PEN)
                return false;

            if (m.Msg == NativeInput.WM_POINTERDOWN)
            {
                if (_activePointerId != 0 && _activePointerId != pid)
                {
                    m.Result = IntPtr.Zero;
                    return true;
                }
                _activePointerId = pid;
                BeginPress(PointerScreenPoint(m.LParam), true);
                m.Result = IntPtr.Zero;
                return true;
            }
            if (m.Msg == NativeInput.WM_POINTERUPDATE)
            {
                if (_activePointerId == pid && _pressed)
                    MovePress(PointerScreenPoint(m.LParam));
                m.Result = IntPtr.Zero;
                return true;
            }
            if (m.Msg == NativeInput.WM_POINTERUP)
            {
                if (_activePointerId == pid)
                {
                    _activePointerId = 0;
                    EndPress(PointerScreenPoint(m.LParam));
                }
                m.Result = IntPtr.Zero;
                return true;
            }
            if (m.Msg == NativeInput.WM_POINTERCAPTURECHANGED)
            {
                if (_activePointerId == pid)
                {
                    _activePointerId = 0;
                    CancelOrFinishLostCapture();
                }
                m.Result = IntPtr.Zero;
                return true;
            }
            return false;
        }

        private void OnMouseDownDock(object sender, MouseEventArgs e)
        {
            if (e.Button != MouseButtons.Left) return;
            if (_activePointerId != 0 || NativeInput.IsTouchSynthesizedMouseMessage()) return;
            BeginPress(PointToScreen(e.Location), false);
        }

        private void BeginPress(Point screenPt, bool isTouch)
        {
            WakeFromIdle();
            _gliding = false;
            _pressed = true;
            _dragging = false;
            _repeatingBackspace = false;
            _holdingVoice = false;
            _voiceHoldCancelPending = false;
            _voiceHoldTimer.Stop();
            _voiceHoldStopDelayTimer.Stop();
            _pressScreen = screenPt;
            _pressFormLoc = Location;
            _pressDragThresholdPx = isTouch ? S(14) : _dragThresholdPx;
            Point localPt = PointToClient(screenPt);
            _pressedSlot = _config.Collapsed ? null : HitTestButton(localPt);
            if (!isTouch)
                Capture = true;

            if (_pressedSlot != null && _pressedSlot.Kind == DockButtonKind.Backspace)
            {
                _repeatTimer.Interval = 420;
                _repeatTimer.Start();
            }
            else if (_pressedSlot != null
                && _pressedSlot.Kind == DockButtonKind.Voice
                && _config.VoiceTriggerMode == "hold"
                && _bridge.State != DictationState.Recording)
            {
                // Hold-to-Talk mode: Voice button is dedicated to push-to-talk (never drags);
                // Tap-Toggle mode keeps Voice draggable like every other button.
                StartVoiceHoldImmediate();
            }

            _surfaceDirty = true;
            RenderLayered();
        }

        private void StartVoiceHoldImmediate()
        {
            _holdingVoice = true;
            _holdStartedUtc = DateTime.UtcNow;
            WakeFromIdle();
            _keepVisibleUntil = DateTime.UtcNow.AddSeconds(8);

            string err;
            if (!_bridge.StartDictationForHold(out err))
            {
                _holdingVoice = false;
                _tray.ShowBalloonTip(2500, Strings.T("app.title"), err, ToolTipIcon.Warning);
            }
            else
            {
                EnsureMotionTimerRunning();
            }
        }

        private void OnMouseMoveDock(object sender, MouseEventArgs e)
        {
            if (!_pressed)
            {
                if (NativeInput.IsTouchSynthesizedMouseMessage()) return;
                // Real mouse hover movement wakes from idle; stationary phantom touch cursor does NOT block idle dimming
                if (Math.Abs(e.X - _lastHoverLocal.X) > 2 || Math.Abs(e.Y - _lastHoverLocal.Y) > 2)
                {
                    _lastHoverLocal = e.Location;
                    WakeFromIdle();
                }
                return;
            }
            if (_activePointerId != 0 || NativeInput.IsTouchSynthesizedMouseMessage()) return;
            MovePress(PointToScreen(e.Location));
        }

        private void MovePress(Point screenPt)
        {
            if (!_pressed) return;

            int dx = screenPt.X - _pressScreen.X;
            int dy = screenPt.Y - _pressScreen.Y;

            // Never convert an active Hold-to-Talk voice press or Backspace repeat into a dock drag
            if (!_dragging && !_repeatingBackspace && !_holdingVoice)
            {
                if (Math.Abs(dx) > _pressDragThresholdPx || Math.Abs(dy) > _pressDragThresholdPx)
                {
                    _dragging = true;
                    _repeatTimer.Stop();
                    _voiceHoldTimer.Stop();
                    _pressedSlot = null;
                    _surfaceDirty = true;
                    RenderLayered();
                }
            }

            if (!_dragging) return;

            Rectangle monBounds;
            Rectangle workArea;
            NativeInput.GetLivePrimaryMonitorRects(out monBounds, out workArea);
            // Allow subtle overhang into left/right bezel while dragging expanded dock so user can push-to-collapse naturally
            int bezelSlack = _config.Collapsed ? 0 : S(18);
            Point target = ClampForDrag(new Point(_pressFormLoc.X + dx, _pressFormLoc.Y + dy), workArea, bezelSlack);
            if (target != Location)
            {
                Location = target;
                PushLayeredOnly();
            }
        }

        private void OnBackspaceRepeatTick(object sender, EventArgs e)
        {
            if (!_pressed || _dragging || _pressedSlot == null || _pressedSlot.Kind != DockButtonKind.Backspace)
            {
                _repeatTimer.Stop();
                return;
            }
            _repeatingBackspace = true;
            _repeatTimer.Interval = 70;
            WakeFromIdle();
            NativeInput.SendKeyTap(NativeInput.VK_BACK);
            _surfaceDirty = true;
            RenderLayered();
        }

        private void OnVoiceHoldTick(object sender, EventArgs e)
        {
            _voiceHoldTimer.Stop();
            if (!_pressed || _dragging || _pressedSlot == null || _pressedSlot.Kind != DockButtonKind.Voice)
                return;
            if (_config.VoiceTriggerMode != "hold")
                return;

            StartVoiceHoldImmediate();
            _surfaceDirty = true;
            RenderLayered();
        }

        private void OnVoiceHoldStopDelayTick(object sender, EventArgs e)
        {
            _voiceHoldStopDelayTimer.Stop();
            bool shouldCancel = _voiceHoldCancelPending;
            _voiceHoldCancelPending = false;
            string err;
            if (shouldCancel)
            {
                if (_bridge.State != DictationState.Idle)
                    _bridge.CancelActiveSession(out err);
            }
            else if (_bridge.State == DictationState.Recording)
            {
                _bridge.StopDictationForHold(out err);
                EnsureMotionTimerRunning();
            }
            _surfaceDirty = true;
            RenderLayered();
        }

        private void FinishVoiceHoldRelease()
        {
            _holdingVoice = false;
            WakeFromIdle();
            _keepVisibleUntil = DateTime.UtcNow.AddSeconds(6);

            double heldMs = (DateTime.UtcNow - _holdStartedUtc).TotalMilliseconds;
            if (heldMs < 180.0)
            {
                // Accidental ultra-brief tap in Hold-to-Talk mode: cancel cleanly once OpenLess opens mic
                _voiceHoldCancelPending = true;
                _voiceHoldStopDelayTimer.Interval = 280;
                _voiceHoldStopDelayTimer.Start();
            }
            else if (heldMs < 380.0)
            {
                // Short utterance guard: wait until OpenLess finishes opening mic before sending stop toggle
                _voiceHoldCancelPending = false;
                _voiceHoldStopDelayTimer.Interval = Math.Max(120, (int)Math.Ceiling(400.0 - heldMs));
                _voiceHoldStopDelayTimer.Start();
            }
            else
            {
                string err;
                _bridge.StopDictationForHold(out err);
                EnsureMotionTimerRunning();
            }
            _surfaceDirty = true;
            RenderLayered();
        }

        private void CancelOrFinishLostCapture()
        {
            _repeatTimer.Stop();
            _voiceHoldTimer.Stop();
            bool wasHoldingVoice = _holdingVoice;
            _pressed = false;
            _dragging = false;
            _repeatingBackspace = false;
            _holdingVoice = false;
            _pressedSlot = null;
            if (wasHoldingVoice)
            {
                FinishVoiceHoldRelease();
            }
            else
            {
                _surfaceDirty = true;
                RenderLayered();
            }
        }

        private void OnMouseCaptureChangedDock(object sender, EventArgs e)
        {
            if (_holdingVoice && !Capture && _activePointerId == 0)
            {
                CancelOrFinishLostCapture();
            }
        }

        private void OnMouseUpDock(object sender, MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Right)
            {
                WakeFromIdle();
                ContextMenuStrip.Show(PointToScreen(e.Location));
                return;
            }
            if (e.Button != MouseButtons.Left) return;
            if (_activePointerId != 0 || NativeInput.IsTouchSynthesizedMouseMessage()) return;
            EndPress(PointToScreen(e.Location));
        }

        private void EndPress(Point screenPt)
        {
            if (!_pressed) return;
            if (Capture) Capture = false;
            _repeatTimer.Stop();
            _voiceHoldTimer.Stop();
            WakeFromIdle();

            bool wasDragging = _dragging;
            bool wasRepeating = _repeatingBackspace;
            bool wasHoldingVoice = _holdingVoice;
            DockButtonSlot clicked = _pressedSlot;

            _pressed = false;
            _dragging = false;
            _repeatingBackspace = false;
            _holdingVoice = false;
            _pressedSlot = null;

            if (wasHoldingVoice)
            {
                FinishVoiceHoldRelease();
                return;
            }

            if (wasDragging)
            {
                Rectangle monBounds;
                Rectangle workArea;
                NativeInput.GetLivePrimaryMonitorRects(out monBounds, out workArea);
                Point dropLoc = Location;

                // Push-into-bezel gesture: dragging expanded dock slightly past left/right edge collapses it cleanly
                bool pushedLeft = !_config.Collapsed && dropLoc.X <= workArea.Left - S(8);
                bool pushedRight = !_config.Collapsed && (dropLoc.X + Width) >= (workArea.Right + S(8));

                string prevEdge = _config.AnchorEdge;
                RecordAnchorFromLocation(dropLoc, workArea);
                if (pushedLeft) _config.AnchorEdge = "left";
                else if (pushedRight) _config.AnchorEdge = "right";

                if (pushedLeft || pushedRight)
                {
                    _config.Collapsed = true;
                    SaveConfigQuietly();
                    RebuildLayout(false, true);
                    UpdateVisibilityAndRender();
                    return;
                }

                // If edge switched (left <-> right), redraw chevron / flush edge-tab orientation
                if (prevEdge != _config.AnchorEdge)
                    _surfaceDirty = true;

                Point finalTarget = ComputeAnchoredLocation(Size, workArea);
                _config.X = finalTarget.X;
                _config.Y = finalTarget.Y;
                SaveConfigQuietly();

                if (_config.EdgeSnap || _config.Collapsed)
                {
                    if (_surfaceDirty) RenderLayered();
                    StartGlide(dropLoc, finalTarget, 185.0);
                }
                else
                {
                    Location = finalTarget;
                    RenderLayered();
                }
                return;
            }

            Point localPt = PointToClient(screenPt);

            // Single tap on collapsed flush edge-tab expands immediately
            if (_config.Collapsed)
            {
                var hit = ClientRectangle;
                hit.Inflate(S(8), S(8));
                if (hit.Contains(localPt))
                {
                    SetCollapsed(false, true);
                    return;
                }
                _surfaceDirty = true;
                RenderLayered();
                return;
            }

            _surfaceDirty = true;
            RenderLayered();
            if (wasRepeating || clicked == null) return;

            DockButtonSlot releaseSlot = HitTestButton(localPt);
            if (releaseSlot == null || releaseSlot.Kind != clicked.Kind) return;

            if (clicked.Kind == DockButtonKind.Voice && _config.VoiceTriggerMode == "hold")
            {
                if (_bridge.State == DictationState.Recording)
                    ExecuteButton(DockButtonKind.Voice);
                return;
            }

            ExecuteButton(clicked.Kind);
        }

        private void ExecuteButton(DockButtonKind kind)
        {
            WakeFromIdle();
            _keepVisibleUntil = (kind == DockButtonKind.Voice || kind == DockButtonKind.Edit)
                ? DateTime.UtcNow.AddSeconds(6)
                : DateTime.UtcNow.AddMilliseconds(900);
            string err;
            switch (kind)
            {
                case DockButtonKind.Voice:
                    if (!_bridge.ToggleDictation(out err))
                        _tray.ShowBalloonTip(2500, Strings.T("app.title"), err, ToolTipIcon.Warning);
                    else
                    {
                        if (_bridge.State != DictationState.Idle)
                            EnsureMotionTimerRunning();
                        _surfaceDirty = true;
                        RenderLayered();
                    }
                    break;

                case DockButtonKind.Backspace:
                    NativeInput.SendKeyTap(NativeInput.VK_BACK);
                    break;

                case DockButtonKind.Enter:
                    NativeInput.SendKeyTap(NativeInput.VK_RETURN);
                    break;

                case DockButtonKind.Undo:
                    if (_bridge.State != DictationState.Idle)
                    {
                        if (!_bridge.CancelActiveSession(out err))
                            NativeInput.SendKeyTap(NativeInput.VK_ESCAPE);
                        _surfaceDirty = true;
                        RenderLayered();
                    }
                    else
                    {
                        NativeInput.SendCombo(new ushort[] { NativeInput.VK_CONTROL }, NativeInput.VK_Z);
                    }
                    break;

                case DockButtonKind.Edit:
                    if (!_bridge.TriggerSelectionEdit(out err))
                        _tray.ShowBalloonTip(2500, Strings.T("app.title"), err, ToolTipIcon.Warning);
                    break;

                case DockButtonKind.Collapse:
                    SetCollapsed(true, true);
                    break;

                case DockButtonKind.Settings:
                    OpenSettings();
                    break;
            }
        }

        private void EnsureSurfaceBitmap()
        {
            if (!_surfaceDirty && _cachedBitmap != null && _cachedBitmap.Width == Width && _cachedBitmap.Height == Height)
                return;

            if (_cachedBitmap != null)
            {
                _cachedBitmap.Dispose();
                _cachedBitmap = null;
            }

            var bmp = new Bitmap(Width, Height, PixelFormat.Format32bppPArgb);
            using (var g = Graphics.FromImage(bmp))
            {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.PixelOffsetMode = PixelOffsetMode.HighQuality;
                g.CompositingQuality = CompositingQuality.HighQuality;
                g.Clear(Color.Transparent);

                if (_config.Collapsed)
                    DrawCollapsedEar(g);
                else
                    DrawExpandedDock(g);
            }

            _cachedBitmap = bmp;
            _surfaceDirty = false;
        }

        private void RenderLayered()
        {
            if (!IsHandleCreated || Width <= 0 || Height <= 0) return;
            EnsureSurfaceBitmap();
            PushLayeredOnly();
        }

        private void PushLayeredOnly()
        {
            if (!IsHandleCreated || _cachedBitmap == null) return;
            float clamped = Math.Max(15f, Math.Min(100f, _currentOpacity));
            byte alpha = (byte)Math.Round(clamped * 2.55f);
            NativeInput.SetLayeredBitmap(Handle, _cachedBitmap, Location, alpha);
        }

        private void DrawCollapsedEar(Graphics g)
        {
            bool flushRight = _config.AnchorEdge != "left";
            float inset = Math.Max(0.8f, _dpiScale * 0.5f);
            float bezelBleed = Math.Max(2f, _dpiScale * 1.5f);
            // Bleed past the screen-bezel edge so only the 3 screen-facing sides get the crisp hairline border
            var bodyRect = flushRight
                ? new RectangleF(inset, inset, Width - inset + bezelBleed, Height - inset * 2f)
                : new RectangleF(-bezelBleed, inset, Width - inset + bezelBleed, Height - inset * 2f);
            float rad = S(11);

            Color fill = _pressed
                ? Color.FromArgb(245, 36, 42, 54)
                : Color.FromArgb(238, 22, 24, 30);
            Color border = Color.FromArgb(62, 255, 255, 255);

            using (var path = UiTheme.EdgeTabPath(bodyRect, rad, flushRight))
            using (var bg = new SolidBrush(fill))
            using (var edgePen = new Pen(border, Math.Max(1f, _dpiScale * 0.85f)))
            {
                g.FillPath(bg, path);
                g.DrawPath(edgePen, path);
            }

            // Accent status strip hugging the bezel edge + crisp optical-centered mic glyph
            Color accent;
            Color glyphColor = Color.FromArgb(242, 246, 252);
            if (_bridge.State == DictationState.Recording)
            {
                float wave = (float)Math.Sin(_pulseStep * Math.PI / 8.0) * 0.5f + 0.5f;
                accent = Color.FromArgb(190 + (int)(65 * wave), 225, 29, 72);
                glyphColor = Color.FromArgb(254, 205, 211);
            }
            else if (_bridge.State == DictationState.Processing)
            {
                accent = Color.FromArgb(245, 158, 11);
                glyphColor = Color.FromArgb(254, 243, 199);
            }
            else
            {
                accent = UiTheme.Accent;
            }

            float barW = Math.Max(2.2f, S(2.6f));
            float barH = S(18);
            float barY = (Height - barH) / 2f;
            float barX = flushRight ? (Width - barW - S(2.2f)) : S(2.2f);
            using (var bp = UiTheme.RoundedRect(new RectangleF(barX, barY, barW, barH), barW / 2f))
            using (var bb = new SolidBrush(accent))
                g.FillPath(bb, bp);

            // Optically centered compact microphone icon inside the rounded inward face
            float gSz = S(12.5f);
            float gx = flushRight
                ? (Width - barW - S(3.5f) - gSz) / 2f + S(1.2f)
                : barX + barW + (Width - barX - barW - gSz) / 2f - S(0.8f);
            float gy = (Height - gSz) / 2f;
            GlyphRenderer.DrawIcon(
                g,
                DockButtonKind.Voice,
                new RectangleF(gx, gy, gSz, gSz),
                glyphColor,
                Math.Max(1.3f, 1.35f * _dpiScale),
                _bridge.State,
                _pulseStep);
        }

        private void DrawExpandedDock(Graphics g)
        {
            int margin = S(1);
            int pad = S(5);
            float btnSize = S(_config.ButtonDip());
            float innerR = btnSize * 0.5f;
            // Concentric geometry: outer radius = inner radius + padding
            float outerR = innerR + pad;

            var pillRect = new RectangleF(margin, margin, Width - margin * 2 - 1f, Height - margin * 2 - 1f);

            // Crisp shadowless matte graphite capsule + clean 1px edge (no outer halo at any opacity)
            using (var path = UiTheme.RoundedRect(pillRect, outerR))
            using (var bg = new SolidBrush(Color.FromArgb(242, 22, 24, 30)))
            using (var edge = new Pen(Color.FromArgb(54, 255, 255, 255), Math.Max(1f, _dpiScale * 0.85f)))
            {
                g.FillPath(bg, path);
                g.DrawPath(edge, path);
            }

            // Quiet hairline divider before utility footer
            if (_hasDivider)
            {
                using (var divPen = new Pen(Color.FromArgb(34, 255, 255, 255), Math.Max(1f, _dpiScale * 0.8f)))
                    g.DrawLine(divPen, _divA, _divB);
            }

            for (int i = 0; i < _slots.Count; i++)
                DrawSlot(g, _slots[i]);
        }

        private void DrawSlot(Graphics g, DockButtonSlot slot)
        {
            bool isDown = _pressed && !_dragging && _pressedSlot == slot;
            RectangleF r = slot.Bounds;

            if (slot.IsCollapseSlot)
            {
                if (isDown)
                {
                    var hl = r;
                    hl.Inflate(-S(2), -S(1));
                    using (var hp = UiTheme.RoundedRect(hl, Math.Min(hl.Width, hl.Height) / 2f))
                    using (var hb = new SolidBrush(Color.FromArgb(34, 255, 255, 255)))
                        g.FillPath(hb, hp);
                }

                // Chevron points toward anchored bezel (› on right edge, ‹ on left edge) to signify "tuck to edge"
                Color chevronColor = isDown ? Color.FromArgb(248, 250, 252) : Color.FromArgb(164, 174, 190);
                float cSz = S(13);
                var cBox = new RectangleF(r.X + (r.Width - cSz) / 2f, r.Y + (r.Height - cSz) / 2f, cSz, cSz);
                GlyphRenderer.DrawChevron(g, cBox, chevronColor, Math.Max(1.4f, 1.55f * _dpiScale), _config.AnchorEdge != "left");
                return;
            }

            if (slot.IsHandleSlot)
            {
                // Quiet aligned three-dot handle — no competing circle
                if (isDown)
                {
                    var hl = r;
                    hl.Inflate(-S(2), -S(1));
                    using (var hp = UiTheme.RoundedRect(hl, Math.Min(hl.Width, hl.Height) / 2f))
                    using (var hb = new SolidBrush(Color.FromArgb(32, 255, 255, 255)))
                        g.FillPath(hb, hp);
                }

                Color dotColor = isDown ? Color.FromArgb(245, 248, 252) : Color.FromArgb(148, 158, 174);
                float cx = r.X + r.Width / 2f;
                float cy = r.Y + r.Height / 2f;
                float dot = Math.Max(2.2f, S(2.5f));
                float step = S(5.4f);
                using (var db = new SolidBrush(dotColor))
                {
                    for (int i = -1; i <= 1; i++)
                    {
                        if (_config.Orientation == "vertical")
                            g.FillEllipse(db, cx + i * step - dot / 2f, cy - dot / 2f, dot, dot);
                        else
                            g.FillEllipse(db, cx - dot / 2f, cy + i * step - dot / 2f, dot, dot);
                    }
                }
                return;
            }

            if (isDown)
                r.Inflate(-S(1.2f), -S(1.2f));

            // Single accent color for Voice; unified calm elevated graphite for action keys
            Color fill;
            Color iconColor = Color.FromArgb(248, 250, 252);

            if (slot.Kind == DockButtonKind.Voice)
            {
                if (_bridge.State == DictationState.Recording)
                    fill = isDown ? Color.FromArgb(190, 18, 60) : Color.FromArgb(225, 29, 72);
                else if (_bridge.State == DictationState.Processing)
                    fill = isDown ? Color.FromArgb(180, 83, 9) : Color.FromArgb(217, 119, 6);
                else
                    fill = isDown ? UiTheme.AccentHover : UiTheme.Accent;
            }
            else if (slot.Kind == DockButtonKind.Backspace && _repeatingBackspace)
            {
                fill = UiTheme.Accent;
            }
            else
            {
                fill = isDown ? Color.FromArgb(56, 63, 78) : Color.FromArgb(35, 39, 48);
                iconColor = isDown ? Color.White : Color.FromArgb(226, 232, 240);
            }

            using (var b = new SolidBrush(fill))
                g.FillEllipse(b, r);

            // Subtle recording pulse ring only when actively recording
            if (slot.Kind == DockButtonKind.Voice && _bridge.State == DictationState.Recording)
            {
                float wave = (float)Math.Sin(_pulseStep * Math.PI / 8.0) * 0.5f + 0.5f;
                int ringA = 110 + (int)(120 * wave);
                using (var pp = new Pen(Color.FromArgb(ringA, 253, 164, 175), Math.Max(1.6f, 1.7f * _dpiScale)))
                {
                    var rr = r;
                    rr.Inflate(-_dpiScale, -_dpiScale);
                    g.DrawEllipse(pp, rr);
                }
            }

            float gSize = r.Width * 0.48f;
            var gBox = new RectangleF(r.X + (r.Width - gSize) / 2f, r.Y + (r.Height - gSize) / 2f, gSize, gSize);
            float stroke = Math.Max(1.4f, 1.65f * _dpiScale);
            GlyphRenderer.DrawIcon(g, slot.Kind, gBox, iconColor, stroke, _bridge.State, _pulseStep);
        }

        internal static Icon BuildBrandIcon()
        {
            try
            {
                using (var bmp = new Bitmap(48, 48, PixelFormat.Format32bppArgb))
                using (var g = Graphics.FromImage(bmp))
                {
                    g.SmoothingMode = SmoothingMode.AntiAlias;
                    g.PixelOffsetMode = PixelOffsetMode.HighQuality;
                    GlyphRenderer.DrawBrandMark(g, new RectangleF(1f, 1f, 46f, 46f), true);
                    IntPtr hIcon = bmp.GetHicon();
                    try
                    {
                        using (var wrapped = Icon.FromHandle(hIcon))
                        {
                            return (Icon)wrapped.Clone();
                        }
                    }
                    finally
                    {
                        NativeInput.DestroyIcon(hIcon);
                    }
                }
            }
            catch
            {
                return SystemIcons.Application;
            }
        }

        private static Icon BuildTrayIcon()
        {
            return BuildBrandIcon();
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                SystemEvents.DisplaySettingsChanged -= OnSystemDisplaySettingsChanged;
                SystemEvents.UserPreferenceChanged -= OnSystemUserPreferenceChanged;
                _pollTimer.Dispose();
                _repeatTimer.Dispose();
                _voiceHoldTimer.Dispose();
                _voiceHoldStopDelayTimer.Dispose();
                _motionTimer.Dispose();
                if (_cachedBitmap != null)
                {
                    _cachedBitmap.Dispose();
                    _cachedBitmap = null;
                }
                _tray.Visible = false;
                if (_tray.Icon != null && _tray.Icon != SystemIcons.Application)
                    _tray.Icon.Dispose();
                _tray.Dispose();
                if (_taskbarAnchor != null && !_taskbarAnchor.IsDisposed)
                {
                    _taskbarAnchor.Shutdown();
                    _taskbarAnchor.Dispose();
                }
                if (_settingsForm != null && !_settingsForm.IsDisposed)
                    _settingsForm.Dispose();
            }
            base.Dispose(disposing);
        }
    }
}
