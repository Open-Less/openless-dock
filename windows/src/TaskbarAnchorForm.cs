using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Windows.Forms;
using Microsoft.Win32;

namespace OpenLessDock
{
    /// <summary>
    /// Compact pill embedded cleanly inside the empty area of Windows 11's bottom
    /// taskbar (including tablet collapsed taskbar mode). Uses relative right-edge
    /// anchoring and live Win32 monitor geometry so rotating landscape <-> portrait
    /// always keeps it cleanly aligned on the bottom bar.
    /// </summary>
    public sealed class TaskbarAnchorForm : Form
    {
        private readonly Action _onToggle;
        private readonly Action _onOpenSettings;
        private float _dpi;
        private readonly System.Windows.Forms.Timer _zOrderTimer;

        private bool _dockActive;
        private bool _enabled;
        private bool _pressed;
        private bool _dragging;
        private Point _pressScreen;
        private Point _pressLoc;
        private bool _hasCustomOffset;
        private int _customRightOffsetPx;

        private Rectangle _lastMonBounds;
        private Rectangle _lastWorkArea;

        public TaskbarAnchorForm(Action onToggle, Action onOpenSettings)
        {
            _onToggle = onToggle;
            _onOpenSettings = onOpenSettings;
            _dpi = NativeInput.GetSystemDpiScale();
            _dockActive = true;
            _enabled = false;

            Text = "OpenLessDockBottomToggle";
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            TopMost = true;
            StartPosition = FormStartPosition.Manual;
            DoubleBuffered = true;
            Cursor = Cursors.Hand;

            Size = new Size(S(46), S(20));
            PlaceOnBottomBar();

            MouseDown += OnMouseDownPill;
            MouseMove += OnMouseMovePill;
            MouseUp += OnMouseUpPill;

            SystemEvents.DisplaySettingsChanged += OnDisplaySettingsChanged;

            // Only run Z-order & rotation watchdog while the optional pill is actually enabled
            _zOrderTimer = new System.Windows.Forms.Timer();
            _zOrderTimer.Interval = 900;
            _zOrderTimer.Tick += delegate
            {
                if (!_enabled || IsDisposed) return;
                Rectangle mon;
                Rectangle work;
                NativeInput.GetLivePrimaryMonitorRects(out mon, out work);
                if (mon != _lastMonBounds || work != _lastWorkArea)
                {
                    PlaceOnBottomBar();
                    if (Visible && IsHandleCreated) RenderPill();
                }
                if (Visible && IsHandleCreated)
                    NativeInput.EnsureTopMost(Handle);
            };
        }

        private int S(float dip)
        {
            return Math.Max(1, (int)Math.Round(dip * _dpi));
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
            if (m.Msg == NativeInput.WM_DISPLAYCHANGE
                || m.Msg == NativeInput.WM_SETTINGCHANGE
                || m.Msg == NativeInput.WM_DPICHANGED)
            {
                HandleDisplayGeometryChanged();
            }
            base.WndProc(ref m);
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            RenderPill();
        }

        private void OnDisplaySettingsChanged(object sender, EventArgs e)
        {
            HandleDisplayGeometryChanged();
        }

        public void HandleDisplayGeometryChanged()
        {
            if (IsDisposed) return;
            if (InvokeRequired)
            {
                try { BeginInvoke(new Action(HandleDisplayGeometryChanged)); } catch { }
                return;
            }
            float newDpi = NativeInput.GetSystemDpiScale();
            if (Math.Abs(newDpi - _dpi) > 0.01f)
            {
                _dpi = newDpi;
                Size = new Size(S(46), S(20));
            }
            PlaceOnBottomBar();
            if (_enabled && Visible && IsHandleCreated)
            {
                RenderPill();
                NativeInput.EnsureTopMost(Handle);
            }
        }

        public void SyncDockVisible(bool dockActive)
        {
            if (IsDisposed) return;
            if (InvokeRequired)
            {
                BeginInvoke(new Action<bool>(SyncDockVisible), dockActive);
                return;
            }
            _dockActive = dockActive;
            if (_enabled && Visible)
            {
                RenderPill();
                NativeInput.EnsureTopMost(Handle);
            }
        }

        public void SetEnabled(bool showOnBottomBar)
        {
            if (IsDisposed) return;
            if (InvokeRequired)
            {
                BeginInvoke(new Action<bool>(SetEnabled), showOnBottomBar);
                return;
            }
            _enabled = showOnBottomBar;
            if (_enabled)
            {
                PlaceOnBottomBar();
                if (!Visible) Show();
                RenderPill();
                NativeInput.EnsureTopMost(Handle);
                if (!_zOrderTimer.Enabled) _zOrderTimer.Start();
            }
            else
            {
                if (_zOrderTimer.Enabled) _zOrderTimer.Stop();
                if (Visible) Hide();
            }
        }

        public void Shutdown()
        {
            if (_zOrderTimer != null) _zOrderTimer.Stop();
            if (!IsDisposed) Close();
        }

        private void PlaceOnBottomBar()
        {
            Rectangle bounds;
            Rectangle work;
            NativeInput.GetLivePrimaryMonitorRects(out bounds, out work);
            _lastMonBounds = bounds;
            _lastWorkArea = work;

            int barHeight = Math.Max(S(24), Math.Min(S(56), bounds.Bottom - work.Bottom));
            int y = bounds.Bottom - barHeight + (barHeight - Height) / 2;
            if (y + Height > bounds.Bottom) y = bounds.Bottom - Height - S(2);

            // On Windows 10 (classic Shell_TrayWnd without Win11 XAML bridge), anchor cleanly left of ReBarWindow32's
            // right edge / TrayNotifyWnd so the pill never overlaps News & Interests or the ^ tray chevron.
            int defaultOffset = bounds.Width < S(900) ? S(252) : S(296);
            int rawX;
            int win10ClearRight;
            if (!_hasCustomOffset && NativeInput.TryGetWin10TaskbarClearRightEdge(bounds, out win10ClearRight))
            {
                rawX = win10ClearRight - Width - S(14);
            }
            else
            {
                int rightOffset = _hasCustomOffset ? _customRightOffsetPx : defaultOffset;
                rawX = bounds.Right - rightOffset;
            }
            int x = Math.Max(bounds.Left + S(8), Math.Min(bounds.Right - Width - S(8), rawX));
            Location = new Point(x, y);
        }

        private void OnMouseDownPill(object sender, MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Right)
            {
                if (_onOpenSettings != null) _onOpenSettings();
                return;
            }
            if (e.Button != MouseButtons.Left) return;

            _pressed = true;
            _dragging = false;
            _pressScreen = PointToScreen(e.Location);
            _pressLoc = Location;
            Capture = true;
            RenderPill();
        }

        private void OnMouseMovePill(object sender, MouseEventArgs e)
        {
            if (!_pressed) return;
            Point now = PointToScreen(e.Location);
            int dx = now.X - _pressScreen.X;
            if (!_dragging && Math.Abs(dx) > S(10))
                _dragging = true;
            if (!_dragging) return;

            Rectangle bounds;
            Rectangle work;
            NativeInput.GetLivePrimaryMonitorRects(out bounds, out work);
            int nx = Math.Max(bounds.Left + S(8), Math.Min(bounds.Right - Width - S(8), _pressLoc.X + dx));
            if (nx != Location.X)
            {
                Location = new Point(nx, Location.Y);
                RenderPill();
            }
        }

        private void OnMouseUpPill(object sender, MouseEventArgs e)
        {
            if (e.Button != MouseButtons.Left) return;
            Capture = false;
            bool wasDrag = _dragging;
            _pressed = false;
            _dragging = false;

            if (wasDrag)
            {
                Rectangle bounds;
                Rectangle work;
                NativeInput.GetLivePrimaryMonitorRects(out bounds, out work);
                _hasCustomOffset = true;
                _customRightOffsetPx = Math.Max(Width + S(8), bounds.Right - Location.X);
                RenderPill();
                return;
            }

            RenderPill();
            var hit = ClientRectangle;
            hit.Inflate(S(8), S(8));
            if (hit.Contains(e.Location) && _onToggle != null)
                _onToggle();
        }

        private void RenderPill()
        {
            if (!IsHandleCreated || Width <= 0 || Height <= 0) return;

            using (var bmp = new Bitmap(Width, Height, PixelFormat.Format32bppPArgb))
            {
                using (var g = Graphics.FromImage(bmp))
                {
                    g.SmoothingMode = SmoothingMode.AntiAlias;
                    g.PixelOffsetMode = PixelOffsetMode.HighQuality;
                    g.Clear(Color.Transparent);

                    var r = new RectangleF(1f, 1f, Width - 3f, Height - 3f);
                    float rad = r.Height / 2f;

                    Color bg;
                    Color border;
                    Color fg;
                    Color dotColor;

                    if (_dockActive)
                    {
                        bg = _pressed ? UiTheme.AccentHover : UiTheme.Accent;
                        border = Color.FromArgb(40, 255, 255, 255);
                        fg = Color.White;
                        dotColor = Color.FromArgb(225, 255, 255, 255);
                    }
                    else
                    {
                        bg = _pressed ? Color.FromArgb(225, 206, 212, 222) : Color.FromArgb(232, 226, 230, 237);
                        border = Color.FromArgb(190, 184, 193, 208);
                        fg = Color.FromArgb(71, 85, 105);
                        dotColor = Color.FromArgb(148, 163, 184);
                    }

                    using (var p = UiTheme.RoundedRect(r, rad))
                    using (var b = new SolidBrush(bg))
                    using (var pen = new Pen(border, Math.Max(1f, _dpi * 0.85f)))
                    {
                        g.FillPath(b, p);
                        g.DrawPath(pen, p);
                    }

                    // Left: crisp monochrome mic icon; Right: compact status dot (on=filled bright, off=hollow ring)
                    float iconSz = r.Height * 0.62f;
                    float iconX = r.X + r.Width * 0.22f;
                    float iconY = r.Y + (r.Height - iconSz) / 2f;
                    GlyphRenderer.DrawIcon(
                        g,
                        DockButtonKind.Voice,
                        new RectangleF(iconX, iconY, iconSz, iconSz),
                        fg,
                        Math.Max(1.25f, 1.35f * _dpi),
                        DictationState.Idle,
                        0);

                    float dotD = r.Height * 0.28f;
                    float dotX = r.Right - r.Width * 0.24f - dotD / 2f;
                    float dotY = r.Y + (r.Height - dotD) / 2f;
                    if (_dockActive)
                    {
                        using (var db = new SolidBrush(dotColor))
                            g.FillEllipse(db, dotX, dotY, dotD, dotD);
                    }
                    else
                    {
                        using (var dp = new Pen(dotColor, Math.Max(1.2f, 1.25f * _dpi)))
                            g.DrawEllipse(dp, dotX, dotY, dotD, dotD);
                    }
                }

                NativeInput.SetLayeredBitmap(Handle, bmp, Location, 250);
            }
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                SystemEvents.DisplaySettingsChanged -= OnDisplaySettingsChanged;
                if (_zOrderTimer != null)
                    _zOrderTimer.Dispose();
            }
            base.Dispose(disposing);
        }
    }
}
