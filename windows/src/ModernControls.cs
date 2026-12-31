using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace OpenLessDock
{
    public static class UiTheme
    {
        public static readonly Color PageBg = Color.FromArgb(250, 250, 251);
        public static readonly Color Surface = Color.FromArgb(255, 255, 255);
        public static readonly Color SubtleSurface = Color.FromArgb(241, 243, 246);
        public static readonly Color Hairline = Color.FromArgb(230, 233, 239);
        public static readonly Color BorderStrong = Color.FromArgb(207, 213, 224);
        public static readonly Color TextPrimary = Color.FromArgb(17, 24, 39);
        public static readonly Color TextSecondary = Color.FromArgb(100, 110, 126);
        public static readonly Color TextMuted = Color.FromArgb(136, 146, 162);

        // Single restrained accent for primary action and active selection only
        public static readonly Color Accent = Color.FromArgb(29, 99, 237);
        public static readonly Color AccentHover = Color.FromArgb(23, 82, 204);
        public static readonly Color StatusOk = Color.FromArgb(22, 163, 74);
        public static readonly Color StatusIdle = Color.FromArgb(148, 163, 184);

        public static GraphicsPath RoundedRect(RectangleF bounds, float radius)
        {
            float d = radius * 2f;
            if (d > bounds.Width) d = bounds.Width;
            if (d > bounds.Height) d = bounds.Height;
            var path = new GraphicsPath();
            if (d <= 0.5f)
            {
                path.AddRectangle(bounds);
                return path;
            }
            path.AddArc(bounds.X, bounds.Y, d, d, 180, 90);
            path.AddArc(bounds.Right - d, bounds.Y, d, d, 270, 90);
            path.AddArc(bounds.Right - d, bounds.Bottom - d, d, d, 0, 90);
            path.AddArc(bounds.X, bounds.Bottom - d, d, d, 90, 90);
            path.CloseFigure();
            return path;
        }

        // Flush D-shaped edge-tab path: rounded on the screen-inward side, straight flush on the screen bezel
        public static GraphicsPath EdgeTabPath(RectangleF bounds, float radius, bool flushRight)
        {
            float d = radius * 2f;
            if (d > bounds.Width * 1.8f) d = bounds.Width * 1.8f;
            if (d > bounds.Height) d = bounds.Height;
            var path = new GraphicsPath();
            if (d <= 0.5f)
            {
                path.AddRectangle(bounds);
                return path;
            }
            if (flushRight)
            {
                // Rounded top-left & bottom-left; straight right edge flush with right bezel
                path.AddArc(bounds.X, bounds.Y, d, d, 180, 90);
                path.AddLine(bounds.X + d / 2f, bounds.Y, bounds.Right, bounds.Y);
                path.AddLine(bounds.Right, bounds.Y, bounds.Right, bounds.Bottom);
                path.AddLine(bounds.Right, bounds.Bottom, bounds.X + d / 2f, bounds.Bottom);
                path.AddArc(bounds.X, bounds.Bottom - d, d, d, 90, 90);
            }
            else
            {
                // Straight left edge flush with left bezel; rounded top-right & bottom-right
                path.AddLine(bounds.X, bounds.Bottom, bounds.X, bounds.Y);
                path.AddLine(bounds.X, bounds.Y, bounds.Right - d / 2f, bounds.Y);
                path.AddArc(bounds.Right - d, bounds.Y, d, d, 270, 90);
                path.AddArc(bounds.Right - d, bounds.Bottom - d, d, d, 0, 90);
                path.AddLine(bounds.Right - d / 2f, bounds.Bottom, bounds.X, bounds.Bottom);
            }
            path.CloseFigure();
            return path;
        }
    }

    public static class GlyphRenderer
    {
        public static void DrawIcon(Graphics g, DockButtonKind kind, RectangleF box, Color color, float strokeWidth, DictationState voiceState, int pulseStep)
        {
            float cx = box.X + box.Width / 2f;
            float cy = box.Y + box.Height / 2f;
            float s = Math.Min(box.Width, box.Height);

            using (var pen = new Pen(color, strokeWidth))
            using (var brush = new SolidBrush(color))
            {
                pen.StartCap = LineCap.Round;
                pen.EndCap = LineCap.Round;
                pen.LineJoin = LineJoin.Round;

                switch (kind)
                {
                    case DockButtonKind.Voice:
                        if (voiceState == DictationState.Recording)
                        {
                            float sq = s * 0.44f;
                            using (var p = UiTheme.RoundedRect(new RectangleF(cx - sq / 2f, cy - sq / 2f, sq, sq), sq * 0.28f))
                                g.FillPath(brush, p);
                        }
                        else if (voiceState == DictationState.Processing)
                        {
                            float dot = s * 0.16f;
                            float span = s * 0.30f;
                            for (int i = -1; i <= 1; i++)
                            {
                                float dy = (float)Math.Sin((pulseStep + (i + 1) * 3) * Math.PI / 4.0) * (s * 0.08f);
                                g.FillEllipse(brush, cx + i * span - dot / 2f, cy + dy - dot / 2f, dot, dot);
                            }
                        }
                        else
                        {
                            float mw = s * 0.32f;
                            float mh = s * 0.48f;
                            float topY = cy - s * 0.40f;
                            using (var mp = UiTheme.RoundedRect(new RectangleF(cx - mw / 2f, topY, mw, mh), mw / 2f))
                                g.DrawPath(pen, mp);

                            float aw = s * 0.62f;
                            float ah = s * 0.46f;
                            g.DrawArc(pen, cx - aw / 2f, cy - s * 0.18f, aw, ah, 8, 164);
                            g.DrawLine(pen, cx, cy + s * 0.28f, cx, cy + s * 0.43f);
                            g.DrawLine(pen, cx - s * 0.19f, cy + s * 0.43f, cx + s * 0.19f, cy + s * 0.43f);
                        }
                        break;

                    case DockButtonKind.Backspace:
                        {
                            // Optical nudge +0.02s right to balance left pointed nose
                            float ox = cx + s * 0.02f;
                            float w = s * 0.82f;
                            float h = s * 0.56f;
                            float left = ox - w / 2f;
                            float top = cy - h / 2f;
                            float tip = w * 0.30f;
                            var pts = new PointF[]
                            {
                                new PointF(left, cy),
                                new PointF(left + tip, top),
                                new PointF(left + w, top),
                                new PointF(left + w, top + h),
                                new PointF(left + tip, top + h)
                            };
                            g.DrawPolygon(pen, pts);

                            float xCx = left + tip + (w - tip) * 0.48f;
                            float xr = h * 0.23f;
                            g.DrawLine(pen, xCx - xr, cy - xr, xCx + xr, cy + xr);
                            g.DrawLine(pen, xCx + xr, cy - xr, xCx - xr, cy + xr);
                        }
                        break;

                    case DockButtonKind.Enter:
                        {
                            float xR = cx + s * 0.32f;
                            float xL = cx - s * 0.32f;
                            float yT = cy - s * 0.26f;
                            float yB = cy + s * 0.13f;
                            float hd = s * 0.18f;
                            g.DrawLines(pen, new PointF[]
                            {
                                new PointF(xR, yT),
                                new PointF(xR, yB),
                                new PointF(xL, yB)
                            });
                            g.DrawLines(pen, new PointF[]
                            {
                                new PointF(xL + hd, yB - hd),
                                new PointF(xL, yB),
                                new PointF(xL + hd, yB + hd)
                            });
                        }
                        break;

                    case DockButtonKind.Undo:
                        {
                            float w = s * 0.70f;
                            float h = s * 0.52f;
                            float left = cx - w / 2f;
                            float top = cy - h * 0.42f;
                            g.DrawArc(pen, left, top, w, h, 200, 175);
                            float hd = s * 0.17f;
                            float ax = left + s * 0.03f;
                            float ay = top + h * 0.28f;
                            g.DrawLines(pen, new PointF[]
                            {
                                new PointF(ax, ay - hd),
                                new PointF(ax, ay),
                                new PointF(ax + hd, ay)
                            });
                        }
                        break;

                    case DockButtonKind.Edit:
                        {
                            // Clean recognizable pencil icon: angled body + nib + baseline
                            float r = s * 0.36f;
                            // Pencil shaft (diagonal)
                            g.DrawLine(pen, cx - r * 0.55f, cy + r * 0.55f, cx + r * 0.65f, cy - r * 0.65f);
                            g.DrawLine(pen, cx - r * 0.15f, cy + r * 0.85f, cx + r * 0.95f, cy - r * 0.25f);
                            // Top cap
                            g.DrawLine(pen, cx + r * 0.65f, cy - r * 0.65f, cx + r * 0.95f, cy - r * 0.25f);
                            // Tip triangle
                            g.DrawLine(pen, cx - r * 0.55f, cy + r * 0.55f, cx - r * 0.82f, cy + r * 0.92f);
                            g.DrawLine(pen, cx - r * 0.15f, cy + r * 0.85f, cx - r * 0.82f, cy + r * 0.92f);
                        }
                        break;

                    case DockButtonKind.Settings:
                        {
                            // Three clean centered dots (quiet handle, never a noisy sun)
                            float dot = Math.Max(2.2f, s * 0.20f);
                            float step = s * 0.36f;
                            for (int i = -1; i <= 1; i++)
                            {
                                g.FillEllipse(brush, cx + i * step - dot / 2f, cy - dot / 2f, dot, dot);
                            }
                        }
                        break;

                    case DockButtonKind.Collapse:
                        DrawChevron(g, box, color, strokeWidth, true);
                        break;
                }
            }
        }

        public static void DrawChevron(Graphics g, RectangleF box, Color color, float strokeWidth, bool pointRight)
        {
            float cx = box.X + box.Width / 2f;
            float cy = box.Y + box.Height / 2f;
            float s = Math.Min(box.Width, box.Height);
            float dx = s * 0.18f;
            float dy = s * 0.30f;
            float dir = pointRight ? 1f : -1f;
            using (var pen = new Pen(color, strokeWidth))
            {
                pen.StartCap = LineCap.Round;
                pen.EndCap = LineCap.Round;
                pen.LineJoin = LineJoin.Round;
                g.DrawLines(pen, new PointF[]
                {
                    new PointF(cx - dir * dx, cy - dy),
                    new PointF(cx + dir * dx, cy),
                    new PointF(cx - dir * dx, cy + dy)
                });
            }
        }

        /// <summary>
        /// Draws the OpenLess Dock brand mark (OpenLess open graphite ring + vertical mini-dock capsule
        /// with cobalt voice orb and two action dots) for tray icons, window icons, and settings headers.
        /// </summary>
        public static void DrawBrandMark(Graphics g, RectangleF box, bool withSquircleBg)
        {
            float s = Math.Min(box.Width, box.Height);
            float ox = box.X + (box.Width - s) / 2f;
            float oy = box.Y + (box.Height - s) / 2f;

            if (withSquircleBg)
            {
                float pad = s * 0.045f;
                float rad = s * 0.225f;
                var bgRect = new RectangleF(ox + pad, oy + pad, s - pad * 2f, s - pad * 2f);
                using (var bgPath = UiTheme.RoundedRect(bgRect, rad))
                using (var bgBrush = new LinearGradientBrush(bgRect, Color.White, Color.FromArgb(244, 247, 251), 90f))
                using (var rimPen = new Pen(Color.FromArgb(26, 15, 23, 42), Math.Max(0.8f, s * 0.025f)))
                {
                    g.FillPath(bgBrush, bgPath);
                    g.DrawPath(rimPen, bgPath);
                }
            }

            float cx = ox + s * 0.455f;
            float cy = oy + s * 0.50f;
            float rMid = s * 0.258f;
            float ringW = Math.Max(1.8f, s * 0.082f);
            var ringRect = new RectangleF(cx - rMid, cy - rMid, rMid * 2f, rMid * 2f);

            using (var ringGrad = new LinearGradientBrush(
                new PointF(ox, oy + s),
                new PointF(ox + s, oy),
                Color.FromArgb(17, 21, 30),
                Color.FromArgb(58, 67, 86)))
            using (var ringPen = new Pen(ringGrad, ringW))
            {
                ringPen.StartCap = LineCap.Flat;
                ringPen.EndCap = LineCap.Flat;
                g.DrawArc(ringPen, ringRect, 52f, 256f);
            }

            float pw = s * 0.185f;
            float ph = s * 0.445f;
            float px = ox + s * 0.735f - pw / 2f;
            float py = cy - ph / 2f;
            var dockRect = new RectangleF(px, py, pw, ph);

            using (var dockPath = UiTheme.RoundedRect(dockRect, pw / 2f))
            using (var dockBrush = new LinearGradientBrush(dockRect, Color.FromArgb(51, 59, 77), Color.FromArgb(20, 24, 34), 90f))
            {
                g.FillPath(dockBrush, dockPath);
            }

            float dcx = px + pw / 2f;
            float orbR = pw * 0.35f;
            float topY = py + pw * 0.50f;
            var orbRect = new RectangleF(dcx - orbR, topY - orbR, orbR * 2f, orbR * 2f);
            using (var orbBrush = new LinearGradientBrush(orbRect, Color.FromArgb(59, 130, 246), Color.FromArgb(26, 92, 230), 90f))
            {
                g.FillEllipse(orbBrush, orbRect);
            }

            float dotR = Math.Max(0.8f, pw * 0.145f);
            float midY = cy + ph * 0.085f;
            float botY = py + ph - pw * 0.43f;
            using (var d1 = new SolidBrush(Color.FromArgb(242, 235, 240, 248)))
            using (var d2 = new SolidBrush(Color.FromArgb(220, 156, 168, 186)))
            {
                g.FillEllipse(d1, dcx - dotR, midY - dotR, dotR * 2f, dotR * 2f);
                g.FillEllipse(d2, dcx - dotR, botY - dotR, dotR * 2f, dotR * 2f);
            }
        }
    }

    public sealed class ModernToggle : Control
    {
        private bool _checked;
        private bool _hovered;
        private bool _pressed;

        public event EventHandler CheckedChanged;

        public bool Checked
        {
            get { return _checked; }
            set
            {
                if (_checked != value)
                {
                    _checked = value;
                    Invalidate();
                    if (CheckedChanged != null) CheckedChanged(this, EventArgs.Empty);
                }
            }
        }

        public ModernToggle()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.SupportsTransparentBackColor, true);
            BackColor = Color.Transparent;
            Cursor = Cursors.Hand;
            Size = new Size(42, 24);
        }

        protected override void OnMouseEnter(EventArgs e)
        {
            _hovered = true;
            Invalidate();
            base.OnMouseEnter(e);
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            _hovered = false;
            Invalidate();
            base.OnMouseLeave(e);
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Left)
            {
                _pressed = true;
                Capture = true;
            }
            base.OnMouseDown(e);
        }

        protected override void OnMouseUp(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Left && _pressed)
            {
                _pressed = false;
                Capture = false;
                var hit = ClientRectangle;
                hit.Inflate(10, 10);
                if (hit.Contains(e.Location))
                    Checked = !Checked;
            }
            base.OnMouseUp(e);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;

            float pad = 1.5f;
            var track = new RectangleF(pad, pad, Width - pad * 2f - 1f, Height - pad * 2f - 1f);
            float r = track.Height / 2f;

            Color bg = _checked
                ? (_hovered ? UiTheme.AccentHover : UiTheme.Accent)
                : (_hovered ? Color.FromArgb(196, 203, 214) : Color.FromArgb(212, 218, 228));

            using (var path = UiTheme.RoundedRect(track, r))
            using (var b = new SolidBrush(bg))
            {
                g.FillPath(b, path);
            }

            float inset = Math.Max(2.5f, track.Height * 0.13f);
            float knob = track.Height - inset * 2f;
            float kx = _checked ? (track.Right - inset - knob) : (track.Left + inset);
            float ky = track.Top + inset;

            using (var sh = new SolidBrush(Color.FromArgb(28, 0, 0, 0)))
                g.FillEllipse(sh, kx, ky + 1f, knob, knob);
            using (var kb = new SolidBrush(Color.White))
                g.FillEllipse(kb, kx, ky, knob, knob);
        }
    }

    public sealed class ModernSegment : Control
    {
        private string[] _items;
        private int _selectedIndex;
        private int _hoverIndex;
        private readonly float _dpi;

        public event EventHandler SelectedIndexChanged;

        public int SelectedIndex
        {
            get { return _selectedIndex; }
            set
            {
                if (_items == null || _items.Length == 0) return;
                if (value < 0) value = 0;
                if (value >= _items.Length) value = _items.Length - 1;
                if (_selectedIndex != value)
                {
                    _selectedIndex = value;
                    Invalidate();
                    if (SelectedIndexChanged != null) SelectedIndexChanged(this, EventArgs.Empty);
                }
            }
        }

        public void SetItems(string[] items)
        {
            _items = items ?? new string[0];
            if (_selectedIndex >= _items.Length) _selectedIndex = Math.Max(0, _items.Length - 1);
            Invalidate();
        }

        public ModernSegment(string[] items, float dpiScale)
        {
            _items = items ?? new string[0];
            _selectedIndex = 0;
            _hoverIndex = -1;
            _dpi = dpiScale;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            BackColor = UiTheme.PageBg;
            Cursor = Cursors.Hand;
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            int idx = IndexFromX(e.X);
            if (idx != _hoverIndex)
            {
                _hoverIndex = idx;
                Invalidate();
            }
            base.OnMouseMove(e);
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            _hoverIndex = -1;
            Invalidate();
            base.OnMouseLeave(e);
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Left)
            {
                int idx = IndexFromX(e.X);
                if (idx >= 0) SelectedIndex = idx;
            }
            base.OnMouseDown(e);
        }

        private int IndexFromX(int x)
        {
            if (_items.Length == 0 || Width <= 0) return -1;
            int idx = x * _items.Length / Width;
            if (idx < 0) idx = 0;
            if (idx >= _items.Length) idx = _items.Length - 1;
            return idx;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.ClearTypeGridFit;

            float pad = 3f * _dpi;
            float outerR = 8f * _dpi;
            float innerR = Math.Max(4f, outerR - pad);

            var outer = new RectangleF(0.5f, 0.5f, Width - 1.5f, Height - 1.5f);
            using (var op = UiTheme.RoundedRect(outer, outerR))
            using (var ob = new SolidBrush(UiTheme.SubtleSurface))
            using (var open = new Pen(UiTheme.Hairline, 1f))
            {
                g.FillPath(ob, op);
                g.DrawPath(open, op);
            }

            if (_items.Length == 0) return;

            float segW = (Width - pad * 2f) / _items.Length;
            float segH = Height - pad * 2f;

            for (int i = 0; i < _items.Length; i++)
            {
                var r = new RectangleF(pad + i * segW, pad, segW, segH);
                bool sel = i == _selectedIndex;
                if (sel)
                {
                    var sr = new RectangleF(r.X, r.Y + 0.8f * _dpi, r.Width, r.Height);
                    using (var sp = UiTheme.RoundedRect(sr, innerR))
                    using (var sb = new SolidBrush(Color.FromArgb(18, 0, 0, 0)))
                        g.FillPath(sb, sp);

                    using (var ip = UiTheme.RoundedRect(r, innerR))
                    using (var ib = new SolidBrush(UiTheme.Surface))
                    using (var ipen = new Pen(Color.FromArgb(20, 15, 23, 42), 1f))
                    {
                        g.FillPath(ib, ip);
                        g.DrawPath(ipen, ip);
                    }
                }

                Color fg = sel
                    ? UiTheme.TextPrimary
                    : (i == _hoverIndex ? UiTheme.TextPrimary : UiTheme.TextSecondary);

                using (var fmt = new StringFormat { Alignment = StringAlignment.Center, LineAlignment = StringAlignment.Center })
                using (var tb = new SolidBrush(fg))
                using (var fnt = new Font(Font, sel ? FontStyle.Bold : FontStyle.Regular))
                {
                    g.DrawString(_items[i], fnt, tb, r, fmt);
                }
            }
        }
    }

    public sealed class ModernSlider : Control
    {
        private int _min;
        private int _max;
        private int _value;
        private bool _dragging;
        private readonly float _dpi;

        public event EventHandler ValueChanged;

        public int Minimum { get { return _min; } set { _min = value; Invalidate(); } }
        public int Maximum { get { return _max; } set { _max = value; Invalidate(); } }

        public int Value
        {
            get { return _value; }
            set
            {
                int v = Math.Max(_min, Math.Min(_max, value));
                if (_value != v)
                {
                    _value = v;
                    Invalidate();
                    if (ValueChanged != null) ValueChanged(this, EventArgs.Empty);
                }
            }
        }

        public ModernSlider(float dpiScale)
        {
            _min = 45;
            _max = 100;
            _value = 95;
            _dpi = dpiScale;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            BackColor = UiTheme.PageBg;
            Cursor = Cursors.Hand;
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Left)
            {
                _dragging = true;
                Capture = true;
                UpdateFromX(e.X);
            }
            base.OnMouseDown(e);
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            if (_dragging) UpdateFromX(e.X);
            base.OnMouseMove(e);
        }

        protected override void OnMouseUp(MouseEventArgs e)
        {
            _dragging = false;
            Capture = false;
            base.OnMouseUp(e);
        }

        private void UpdateFromX(int x)
        {
            float pad = 9f * _dpi;
            float usable = Math.Max(1f, Width - pad * 2f);
            float t = (x - pad) / usable;
            if (t < 0f) t = 0f;
            if (t > 1f) t = 1f;
            Value = _min + (int)Math.Round(t * (_max - _min));
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;

            float pad = 9f * _dpi;
            float cy = Height / 2f;
            float trackH = Math.Max(3f, 3.5f * _dpi);
            float usable = Math.Max(1f, Width - pad * 2f);
            float t = (_max > _min) ? (float)(_value - _min) / (_max - _min) : 0f;
            float knobX = pad + t * usable;

            using (var tp = UiTheme.RoundedRect(new RectangleF(pad, cy - trackH / 2f, usable, trackH), trackH / 2f))
            using (var tb = new SolidBrush(UiTheme.Hairline))
                g.FillPath(tb, tp);

            float fillW = Math.Max(trackH, knobX - pad);
            using (var fp = UiTheme.RoundedRect(new RectangleF(pad, cy - trackH / 2f, fillW, trackH), trackH / 2f))
            using (var fb = new SolidBrush(UiTheme.Accent))
                g.FillPath(fb, fp);

            float kr = 7f * _dpi;
            using (var sh = new SolidBrush(Color.FromArgb(30, 0, 0, 0)))
                g.FillEllipse(sh, knobX - kr, cy - kr + 1f, kr * 2f, kr * 2f);
            using (var kb = new SolidBrush(UiTheme.Surface))
            using (var kp = new Pen(UiTheme.BorderStrong, Math.Max(1f, _dpi * 0.9f)))
            {
                g.FillEllipse(kb, knobX - kr, cy - kr, kr * 2f, kr * 2f);
                g.DrawEllipse(kp, knobX - kr, cy - kr, kr * 2f, kr * 2f);
            }
        }
    }

    public sealed class ModernButton : Control
    {
        private readonly bool _primary;
        private readonly float _dpi;
        private bool _hovered;
        private bool _pressed;

        public event EventHandler ActivatedClick;

        public ModernButton(string text, bool primary, float dpiScale)
        {
            Text = text;
            _primary = primary;
            _dpi = dpiScale;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            BackColor = UiTheme.PageBg;
            Cursor = Cursors.Hand;
        }

        protected override void OnMouseEnter(EventArgs e) { _hovered = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { _hovered = false; if (!_pressed) Invalidate(); base.OnMouseLeave(e); }
        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Left)
            {
                _pressed = true;
                Capture = true;
                Invalidate();
            }
            base.OnMouseDown(e);
        }
        protected override void OnMouseUp(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Left && _pressed)
            {
                _pressed = false;
                Capture = false;
                Invalidate();
                var hit = ClientRectangle;
                hit.Inflate((int)Math.Round(10 * _dpi), (int)Math.Round(10 * _dpi));
                if (hit.Contains(e.Location))
                {
                    if (ActivatedClick != null) ActivatedClick(this, EventArgs.Empty);
                }
            }
            base.OnMouseUp(e);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.ClearTypeGridFit;

            var r = new RectangleF(0.5f, 0.5f, Width - 1.5f, Height - 1.5f);
            float rad = 7f * _dpi;

            Color bg;
            Color fg;
            Color border;
            if (_primary)
            {
                bg = _pressed ? Color.FromArgb(19, 68, 174) : (_hovered ? UiTheme.AccentHover : UiTheme.Accent);
                fg = Color.White;
                border = bg;
            }
            else
            {
                bg = _pressed ? UiTheme.SubtleSurface : (_hovered ? Color.FromArgb(246, 248, 251) : UiTheme.Surface);
                fg = UiTheme.TextPrimary;
                border = UiTheme.Hairline;
            }

            using (var p = UiTheme.RoundedRect(r, rad))
            using (var b = new SolidBrush(bg))
            using (var pen = new Pen(border, 1f))
            {
                g.FillPath(b, p);
                if (!_primary) g.DrawPath(pen, p);
            }

            using (var fmt = new StringFormat { Alignment = StringAlignment.Center, LineAlignment = StringAlignment.Center })
            using (var tb = new SolidBrush(fg))
            {
                g.DrawString(Text, Font, tb, r, fmt);
            }
        }
    }

    public sealed class ButtonOptionRow : Control
    {
        private readonly DockButtonKind _kind;
        private string _title;
        private string _subtitle;
        private readonly float _dpi;
        private readonly ModernToggle _toggle;
        private bool _hovered;

        public event EventHandler CheckedChanged;

        public void SetLabels(string title, string subtitle)
        {
            _title = title ?? "";
            _subtitle = subtitle ?? "";
            Invalidate();
        }

        public bool Checked
        {
            get { return _toggle.Checked; }
            set { _toggle.Checked = value; }
        }

        public ButtonOptionRow(DockButtonKind kind, string title, string subtitle, float dpiScale)
        {
            _kind = kind;
            _title = title;
            _subtitle = subtitle;
            _dpi = dpiScale;

            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            BackColor = UiTheme.PageBg;
            Cursor = Cursors.Hand;

            _toggle = new ModernToggle();
            _toggle.Size = new Size((int)Math.Round(38 * dpiScale), (int)Math.Round(22 * dpiScale));
            _toggle.CheckedChanged += delegate
            {
                Invalidate();
                if (CheckedChanged != null) CheckedChanged(this, EventArgs.Empty);
            };
            Controls.Add(_toggle);
        }

        protected override void OnLayout(LayoutEventArgs levent)
        {
            base.OnLayout(levent);
            int padRight = (int)Math.Round(8 * _dpi);
            _toggle.Location = new Point(Width - _toggle.Width - padRight, (Height - _toggle.Height) / 2);
        }

        protected override void OnMouseEnter(EventArgs e) { _hovered = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { _hovered = false; Invalidate(); base.OnMouseLeave(e); }

        protected override void OnClick(EventArgs e)
        {
            _toggle.Checked = !_toggle.Checked;
            base.OnClick(e);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.ClearTypeGridFit;

            if (_hovered)
            {
                var bgRect = new RectangleF(0, 1, Width - 1, Height - 2);
                using (var p = UiTheme.RoundedRect(bgRect, 8f * _dpi))
                using (var b = new SolidBrush(UiTheme.SubtleSurface))
                    g.FillPath(b, p);
            }

            // Icon badge on left — strictly aligned, monochrome matched to text weight
            float iconBox = 28f * _dpi;
            float ix = 8f * _dpi;
            float iy = (Height - iconBox) / 2f;
            var badgeRect = new RectangleF(ix, iy, iconBox, iconBox);

            Color badgeBg = (_kind == DockButtonKind.Voice && _toggle.Checked)
                ? Color.FromArgb(24, 29, 99, 237)
                : Color.FromArgb(241, 243, 247);
            Color iconFg = (_kind == DockButtonKind.Voice && _toggle.Checked)
                ? UiTheme.Accent
                : (_toggle.Checked ? UiTheme.TextPrimary : UiTheme.TextMuted);

            using (var bp = UiTheme.RoundedRect(badgeRect, 7f * _dpi))
            using (var bb = new SolidBrush(badgeBg))
                g.FillPath(bb, bp);

            float glyphSz = 15f * _dpi;
            var glyphRect = new RectangleF(ix + (iconBox - glyphSz) / 2f, iy + (iconBox - glyphSz) / 2f, glyphSz, glyphSz);
            GlyphRenderer.DrawIcon(g, _kind, glyphRect, iconFg, Math.Max(1.4f, 1.5f * _dpi), DictationState.Idle, 0);

            // Two-line aligned text
            float textX = ix + iconBox + 11f * _dpi;
            float textW = Math.Max(20f, _toggle.Left - textX - 10f * _dpi);

            using (var titleFont = new Font(Strings.FontFamilyName(), 9.2f, FontStyle.Regular))
            using (var subFont = new Font(Strings.FontFamilyName(), 7.8f, FontStyle.Regular))
            using (var titleBrush = new SolidBrush(_toggle.Checked ? UiTheme.TextPrimary : UiTheme.TextSecondary))
            using (var subBrush = new SolidBrush(UiTheme.TextMuted))
            using (var fmtTop = new StringFormat { Alignment = StringAlignment.Near, LineAlignment = StringAlignment.Far, Trimming = StringTrimming.EllipsisCharacter, FormatFlags = StringFormatFlags.NoWrap })
            using (var fmtBot = new StringFormat { Alignment = StringAlignment.Near, LineAlignment = StringAlignment.Near, Trimming = StringTrimming.EllipsisCharacter, FormatFlags = StringFormatFlags.NoWrap })
            {
                float mid = Height * 0.50f;
                g.DrawString(_title, titleFont, titleBrush, new RectangleF(textX, 0, textW, mid), fmtTop);
                g.DrawString(_subtitle, subFont, subBrush, new RectangleF(textX, mid + 1f * _dpi, textW, Height - mid), fmtBot);
            }
        }
    }
}
