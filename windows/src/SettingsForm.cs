using System;
using System.Diagnostics;
using System.Drawing;
using System.Windows.Forms;

namespace OpenLessDock
{
    public sealed class SettingsForm : Form
    {
        private readonly OpenLessBridge _bridge;
        private readonly DockForm _dock;
        private readonly float _dpi;
        private bool _updatingUi;

        private Label _lblTitle;
        private Label _lblConnText;
        private Label _lblSecButtons;
        private Label _lblSecButtonsHint;
        private Label _lblSecLayout;
        private Label _lblSecLayoutHint;

        private ModernToggle _togEnabled;
        private ButtonOptionRow _rowVoice;
        private ButtonOptionRow _rowBackspace;
        private ButtonOptionRow _rowEnter;
        private ButtonOptionRow _rowUndo;
        private ButtonOptionRow _rowEdit;
        private ButtonOptionRow _rowHandle;

        private Label _lblOrientation;
        private Label _lblSize;
        private Label _lblDisplay;
        private Label _lblVoiceTrigger;
        private Label _lblOpacity;
        private Label _lblEdgeSnap;
        private Label _lblEdgeSnapHint;
        private Label _lblIdleDim;
        private Label _lblIdleDimHint;
        private Label _lblTaskbar;
        private Label _lblTaskbarHint;
        private Label _lblLanguage;

        private ModernSegment _segOrientation;
        private ModernSegment _segSize;
        private ModernSegment _segDisplay;
        private ModernSegment _segVoiceTrigger;
        private ModernSegment _segLanguage;
        private ModernToggle _togEdgeSnap;
        private ModernToggle _togIdleDim;
        private ModernToggle _togTaskbar;
        private ModernSlider _sliderOpacity;
        private Label _lblOpacityVal;

        private ModernButton _btnReset;
        private ModernButton _btnDir;
        private ModernButton _btnOpenLess;
        private ModernButton _btnDone;

        private bool _olRunning;
        private Icon _ownedBrandIcon;

        public SettingsForm(DockConfig config, OpenLessBridge bridge, DockForm dock)
        {
            _bridge = bridge;
            _dock = dock;
            _dpi = NativeInput.GetSystemDpiScale();
            _olRunning = _bridge.IsOpenLessRunning();

            ShowIcon = true;
            _ownedBrandIcon = DockForm.BuildBrandIcon();
            Icon = _ownedBrandIcon;
            StartPosition = FormStartPosition.CenterScreen;
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            MinimizeBox = false;
            BackColor = UiTheme.PageBg;
            ForeColor = UiTheme.TextPrimary;
            DoubleBuffered = true;
            Font = new Font(Strings.FontFamilyName(), 9.0f);

            int w = S(468);
            ClientSize = new Size(w, S(660));
            BuildLayout(w);
            SyncFromConfig(config);
            ApplyLocalizedText();
        }

        private int S(float dip)
        {
            return Math.Max(1, (int)Math.Round(dip * _dpi));
        }

        private void BuildLayout(int totalW)
        {
            int padX = S(24);
            int contentW = totalW - padX * 2;
            int y = S(14);

            // Header: 38dp brand mark aligned cleanly beside 2-line title + connection status
            var logoBox = new Panel();
            logoBox.Size = new Size(S(38), S(38));
            logoBox.Location = new Point(padX, y + S(1));
            logoBox.BackColor = Color.Transparent;
            logoBox.Paint += delegate(object s, PaintEventArgs pe)
            {
                pe.Graphics.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
                pe.Graphics.PixelOffsetMode = System.Drawing.Drawing2D.PixelOffsetMode.HighQuality;
                GlyphRenderer.DrawBrandMark(pe.Graphics, new RectangleF(0.5f, 0.5f, logoBox.Width - 1f, logoBox.Height - 1f), true);
            };
            Controls.Add(logoBox);

            int titleX = padX + S(46);
            _lblTitle = new Label();
            _lblTitle.UseMnemonic = false;
            _lblTitle.Font = new Font(Strings.FontFamilyName(), 13.5f, FontStyle.Bold);
            _lblTitle.ForeColor = UiTheme.TextPrimary;
            _lblTitle.BackColor = Color.Transparent;
            _lblTitle.AutoSize = true;
            _lblTitle.Location = new Point(titleX, y);
            Controls.Add(_lblTitle);

            _togEnabled = new ModernToggle();
            _togEnabled.Size = new Size(S(42), S(24));
            _togEnabled.Location = new Point(totalW - padX - _togEnabled.Width, y + S(8));
            _togEnabled.CheckedChanged += OnUiChanged;
            Controls.Add(_togEnabled);

            y += S(25);

            var statusDot = new Panel();
            statusDot.Size = new Size(S(7), S(7));
            statusDot.Location = new Point(titleX + S(1), y + S(6));
            statusDot.BackColor = Color.Transparent;
            statusDot.Paint += delegate(object s, PaintEventArgs pe)
            {
                pe.Graphics.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
                using (var b = new SolidBrush(_olRunning ? UiTheme.StatusOk : UiTheme.StatusIdle))
                    pe.Graphics.FillEllipse(b, 0, 0, statusDot.Width - 1, statusDot.Height - 1);
            };
            Controls.Add(statusDot);

            _lblConnText = new Label();
            _lblConnText.UseMnemonic = false;
            _lblConnText.AutoSize = true;
            _lblConnText.Font = new Font(Strings.FontFamilyName(), 8.4f);
            _lblConnText.ForeColor = UiTheme.TextSecondary;
            _lblConnText.Location = new Point(titleX + S(13), y + S(1));
            Controls.Add(_lblConnText);

            y += S(27);
            AddDivider(padX, y, contentW);
            y += S(12);

            // Section 1: Buttons
            AddSectionHeader(padX, y, contentW, out _lblSecButtons, out _lblSecButtonsHint);
            y += S(23);

            int rowH = S(35);
            int rowGap = S(1);
            int rowBleed = S(8);
            int rowX = padX - rowBleed;
            int rowW = contentW + rowBleed * 2;

            _rowVoice = AddOptionRow(DockButtonKind.Voice, rowX, y, rowW, rowH);
            y += rowH + rowGap;
            _rowBackspace = AddOptionRow(DockButtonKind.Backspace, rowX, y, rowW, rowH);
            y += rowH + rowGap;
            _rowEnter = AddOptionRow(DockButtonKind.Enter, rowX, y, rowW, rowH);
            y += rowH + rowGap;
            _rowUndo = AddOptionRow(DockButtonKind.Undo, rowX, y, rowW, rowH);
            y += rowH + rowGap;
            _rowEdit = AddOptionRow(DockButtonKind.Edit, rowX, y, rowW, rowH);
            y += rowH + rowGap;
            _rowHandle = AddOptionRow(DockButtonKind.Settings, rowX, y, rowW, rowH);
            y += rowH + S(10);

            AddDivider(padX, y, contentW);
            y += S(12);

            // Section 2: Layout & Display (including live Language selector)
            AddSectionHeader(padX, y, contentW, out _lblSecLayout, out _lblSecLayoutHint);
            y += S(24);

            int ctrlW = S(220);
            int ctrlH = S(26);
            int ctrlX = totalW - padX - ctrlW;
            int rowStep = S(30);

            _lblOrientation = AddSettingRowLabel(padX, y, ctrlH);
            _segOrientation = new ModernSegment(new string[] { "", "" }, _dpi);
            _segOrientation.Bounds = new Rectangle(ctrlX, y, ctrlW, ctrlH);
            _segOrientation.Font = new Font(Strings.FontFamilyName(), 8.5f);
            _segOrientation.SelectedIndexChanged += OnUiChanged;
            Controls.Add(_segOrientation);
            y += rowStep;

            _lblSize = AddSettingRowLabel(padX, y, ctrlH);
            _segSize = new ModernSegment(new string[] { "", "", "" }, _dpi);
            _segSize.Bounds = new Rectangle(ctrlX, y, ctrlW, ctrlH);
            _segSize.Font = new Font(Strings.FontFamilyName(), 8.5f);
            _segSize.SelectedIndexChanged += OnUiChanged;
            Controls.Add(_segSize);
            y += rowStep;

            _lblDisplay = AddSettingRowLabel(padX, y, ctrlH);
            _segDisplay = new ModernSegment(new string[] { "", "" }, _dpi);
            _segDisplay.Bounds = new Rectangle(ctrlX, y, ctrlW, ctrlH);
            _segDisplay.Font = new Font(Strings.FontFamilyName(), 8.5f);
            _segDisplay.SelectedIndexChanged += OnUiChanged;
            Controls.Add(_segDisplay);
            y += rowStep;

            _lblVoiceTrigger = AddSettingRowLabel(padX, y, ctrlH);
            _segVoiceTrigger = new ModernSegment(new string[] { "", "" }, _dpi);
            _segVoiceTrigger.Bounds = new Rectangle(ctrlX, y, ctrlW, ctrlH);
            _segVoiceTrigger.Font = new Font(Strings.FontFamilyName(), 8.5f);
            _segVoiceTrigger.SelectedIndexChanged += OnUiChanged;
            Controls.Add(_segVoiceTrigger);
            y += rowStep;

            _lblOpacity = AddSettingRowLabel(padX, y, ctrlH);
            int valW = S(42);
            _sliderOpacity = new ModernSlider(_dpi);
            _sliderOpacity.Bounds = new Rectangle(ctrlX, y + S(1), ctrlW - valW - S(6), S(24));
            _sliderOpacity.ValueChanged += OnUiChanged;
            Controls.Add(_sliderOpacity);

            _lblOpacityVal = new Label();
            _lblOpacityVal.TextAlign = ContentAlignment.MiddleRight;
            _lblOpacityVal.Font = new Font("Consolas", 9.2f);
            _lblOpacityVal.ForeColor = UiTheme.TextSecondary;
            _lblOpacityVal.Bounds = new Rectangle(totalW - padX - valW, y, valW, ctrlH);
            Controls.Add(_lblOpacityVal);
            y += rowStep;

            _togEdgeSnap = AddToggleRow(padX, y, totalW, ctrlH, out _lblEdgeSnap, out _lblEdgeSnapHint);
            y += rowStep;

            _togIdleDim = AddToggleRow(padX, y, totalW, ctrlH, out _lblIdleDim, out _lblIdleDimHint);
            y += rowStep;

            _togTaskbar = AddToggleRow(padX, y, totalW, ctrlH, out _lblTaskbar, out _lblTaskbarHint);
            y += rowStep;

            _lblLanguage = AddSettingRowLabel(padX, y, ctrlH);
            _segLanguage = new ModernSegment(new string[] { "", "", "" }, _dpi);
            _segLanguage.Bounds = new Rectangle(ctrlX, y, ctrlW, ctrlH);
            _segLanguage.Font = new Font(Strings.FontFamilyName(), 8.5f);
            _segLanguage.SelectedIndexChanged += OnUiChanged;
            Controls.Add(_segLanguage);

            y += rowStep + S(6);
            AddDivider(padX, y, contentW);
            y += S(12);

            // Footer utility actions + Done
            int btnH = S(31);
            int btnGap = S(8);

            _btnReset = new ModernButton("", false, _dpi);
            _btnReset.Font = new Font(Strings.FontFamilyName(), 8.6f);
            _btnReset.Bounds = new Rectangle(padX, y, S(88), btnH);
            _btnReset.ActivatedClick += delegate { _dock.ResetPosition(); };
            Controls.Add(_btnReset);

            _btnDir = new ModernButton("", false, _dpi);
            _btnDir.Font = new Font(Strings.FontFamilyName(), 8.6f);
            _btnDir.Bounds = new Rectangle(_btnReset.Right + btnGap, y, S(88), btnH);
            _btnDir.ActivatedClick += delegate
            {
                try
                {
                    Process.Start(new ProcessStartInfo
                    {
                        FileName = "explorer.exe",
                        Arguments = "\"" + ConfigStore.DataDir + "\"",
                        UseShellExecute = true
                    });
                }
                catch
                {
                }
            };
            Controls.Add(_btnDir);

            _btnOpenLess = new ModernButton("", false, _dpi);
            _btnOpenLess.Font = new Font(Strings.FontFamilyName(), 8.6f);
            _btnOpenLess.Bounds = new Rectangle(_btnDir.Right + btnGap, y, S(88), btnH);
            _btnOpenLess.ActivatedClick += delegate
            {
                TopMost = false;
                _bridge.OpenMainWindow();
            };
            Controls.Add(_btnOpenLess);

            _btnDone = new ModernButton("", true, _dpi);
            _btnDone.Font = new Font(Strings.FontFamilyName(), 8.8f, FontStyle.Bold);
            _btnDone.Bounds = new Rectangle(totalW - padX - S(78), y, S(78), btnH);
            _btnDone.ActivatedClick += delegate { Close(); };
            Controls.Add(_btnDone);

            ClientSize = new Size(totalW, y + btnH + S(16));
        }

        private void ApplyLocalizedText()
        {
            string ff = Strings.FontFamilyName();
            Font = new Font(ff, 9.0f);
            Text = Strings.T("app.settingsTitle");
            _lblTitle.Font = new Font(ff, 14.0f, FontStyle.Bold);
            _lblTitle.Text = Strings.T("app.headerTitle") + "  v0.1.0";

            _lblConnText.Font = new Font(ff, 8.4f);
            _lblConnText.Text = BuildStatusSummary();

            _lblSecButtons.Font = new Font(ff, 9.2f, FontStyle.Bold);
            _lblSecButtons.Text = Strings.T("sec.buttons");
            _lblSecButtonsHint.Font = new Font(ff, 8.0f);
            _lblSecButtonsHint.Text = _segVoiceTrigger.SelectedIndex == 1
                ? Strings.T("sec.buttonsHintHold")
                : Strings.T("sec.buttonsHint");

            _rowVoice.SetLabels(
                Strings.T("btn.voice.title"),
                _segVoiceTrigger.SelectedIndex == 1 ? Strings.T("btn.voice.subHold") : Strings.T("btn.voice.subToggle"));
            _rowBackspace.SetLabels(Strings.T("btn.backspace.title"), Strings.T("btn.backspace.sub"));
            _rowEnter.SetLabels(Strings.T("btn.enter.title"), Strings.T("btn.enter.sub"));
            _rowUndo.SetLabels(Strings.T("btn.undo.title"), Strings.T("btn.undo.sub"));
            _rowEdit.SetLabels(Strings.T("btn.edit.title"), Strings.T("btn.edit.sub"));
            _rowHandle.SetLabels(Strings.T("btn.handle.title"), Strings.T("btn.handle.sub"));

            _lblSecLayout.Font = new Font(ff, 9.2f, FontStyle.Bold);
            _lblSecLayout.Text = Strings.T("sec.layout");
            _lblSecLayoutHint.Font = new Font(ff, 8.0f);
            _lblSecLayoutHint.Text = Strings.T("sec.layoutHint");

            _lblOrientation.Font = new Font(ff, 8.9f);
            _lblOrientation.Text = Strings.T("lbl.orientation");
            _segOrientation.Font = new Font(ff, 8.5f);
            _segOrientation.SetItems(new string[] { Strings.T("seg.vertical"), Strings.T("seg.horizontal") });

            _lblSize.Font = new Font(ff, 8.9f);
            _lblSize.Text = Strings.T("lbl.size");
            _segSize.Font = new Font(ff, 8.5f);
            _segSize.SetItems(new string[] { Strings.T("seg.compact"), Strings.T("seg.medium"), Strings.T("seg.large") });

            _lblDisplay.Font = new Font(ff, 8.9f);
            _lblDisplay.Text = Strings.T("lbl.display");
            _segDisplay.Font = new Font(ff, 8.5f);
            _segDisplay.SetItems(new string[] { Strings.T("seg.always"), Strings.T("seg.autoFocus") });

            _lblVoiceTrigger.Font = new Font(ff, 8.9f);
            _lblVoiceTrigger.Text = Strings.T("lbl.voiceTrigger");
            _segVoiceTrigger.Font = new Font(ff, 8.5f);
            _segVoiceTrigger.SetItems(new string[] { Strings.T("seg.voiceToggle"), Strings.T("seg.voiceHold") });

            _lblOpacity.Font = new Font(ff, 8.9f);
            _lblOpacity.Text = Strings.T("lbl.opacity");

            _lblEdgeSnap.Font = new Font(ff, 8.9f);
            _lblEdgeSnap.Text = Strings.T("lbl.edgeSnap");
            _lblEdgeSnapHint.Font = new Font(ff, 7.8f);
            _lblEdgeSnapHint.Text = Strings.T("hint.edgeSnap");

            _lblIdleDim.Font = new Font(ff, 8.9f);
            _lblIdleDim.Text = Strings.T("lbl.idleDim");
            _lblIdleDimHint.Font = new Font(ff, 7.8f);
            _lblIdleDimHint.Text = Strings.T("hint.idleDim");

            _lblTaskbar.Font = new Font(ff, 8.9f);
            _lblTaskbar.Text = Strings.T("lbl.taskbar");
            _lblTaskbarHint.Font = new Font(ff, 7.8f);
            _lblTaskbarHint.Text = Strings.T("hint.taskbar");

            _lblLanguage.Font = new Font(ff, 8.9f);
            _lblLanguage.Text = Strings.T("lbl.language");
            _segLanguage.Font = new Font(ff, 8.5f);
            _segLanguage.SetItems(new string[] { Strings.T("seg.langAuto"), Strings.T("seg.langZh"), Strings.T("seg.langEn") });

            _btnReset.Font = new Font(ff, 8.5f);
            _btnReset.Text = Strings.T("act.reset");
            _btnReset.Invalidate();

            _btnDir.Font = new Font(ff, 8.5f);
            _btnDir.Text = Strings.T("act.configDir");
            _btnDir.Invalidate();

            _btnOpenLess.Font = new Font(ff, 8.5f);
            _btnOpenLess.Text = Strings.T("act.openLess");
            _btnOpenLess.Invalidate();

            _btnDone.Font = new Font(ff, 8.8f, FontStyle.Bold);
            _btnDone.Text = Strings.T("act.done");
            _btnDone.Invalidate();
        }

        private string BuildStatusSummary()
        {
            var prefs = _bridge.ReadPreferences();
            string ol = _olRunning ? Strings.T("status.olRunning") : Strings.T("status.olStopped");
            string sv = prefs.Found
                ? (prefs.SelectionVoiceEnabled ? Strings.T("status.selVoiceOn") : Strings.T("status.selVoiceOff"))
                : Strings.T("status.standaloneReady");
            return ol + " · " + sv;
        }

        private void AddDivider(int x, int y, int width)
        {
            var line = new Panel();
            line.BackColor = UiTheme.Hairline;
            line.Bounds = new Rectangle(x, y, width, 1);
            Controls.Add(line);
        }

        private void AddSectionHeader(int x, int y, int width, out Label titleLbl, out Label hintLbl)
        {
            titleLbl = new Label();
            titleLbl.UseMnemonic = false;
            titleLbl.Font = new Font(Strings.FontFamilyName(), 9.2f, FontStyle.Bold);
            titleLbl.ForeColor = UiTheme.TextPrimary;
            titleLbl.AutoSize = true;
            titleLbl.Location = new Point(x, y);
            Controls.Add(titleLbl);

            hintLbl = new Label();
            hintLbl.UseMnemonic = false;
            hintLbl.Font = new Font(Strings.FontFamilyName(), 8.0f);
            hintLbl.ForeColor = UiTheme.TextMuted;
            hintLbl.TextAlign = ContentAlignment.MiddleRight;
            hintLbl.Bounds = new Rectangle(x + S(124), y, width - S(124), S(18));
            Controls.Add(hintLbl);
        }

        private Label AddSettingRowLabel(int x, int y, int rowH)
        {
            var lbl = new Label();
            lbl.UseMnemonic = false;
            lbl.Font = new Font(Strings.FontFamilyName(), 8.9f);
            lbl.ForeColor = UiTheme.TextPrimary;
            lbl.TextAlign = ContentAlignment.MiddleLeft;
            lbl.Bounds = new Rectangle(x, y, S(124), rowH);
            Controls.Add(lbl);
            return lbl;
        }

        private ModernToggle AddToggleRow(int padX, int y, int totalW, int rowH, out Label lbl, out Label lblHint)
        {
            lbl = AddSettingRowLabel(padX, y, rowH);
            lblHint = new Label();
            lblHint.UseMnemonic = false;
            lblHint.Font = new Font(Strings.FontFamilyName(), 7.8f);
            lblHint.ForeColor = UiTheme.TextMuted;
            lblHint.TextAlign = ContentAlignment.MiddleRight;
            lblHint.Bounds = new Rectangle(padX + S(116), y, totalW - padX * 2 - S(116) - S(46), rowH);
            Controls.Add(lblHint);

            var tog = new ModernToggle();
            tog.Size = new Size(S(38), S(21));
            tog.Location = new Point(totalW - padX - tog.Width, y + (rowH - tog.Height) / 2);
            tog.CheckedChanged += OnUiChanged;
            Controls.Add(tog);
            return tog;
        }

        private ButtonOptionRow AddOptionRow(DockButtonKind kind, int x, int y, int w, int h)
        {
            var row = new ButtonOptionRow(kind, "", "", _dpi);
            row.Bounds = new Rectangle(x, y, w, h);
            row.CheckedChanged += OnUiChanged;
            Controls.Add(row);
            return row;
        }

        public void SyncFromConfig(DockConfig cfg)
        {
            if (cfg == null) return;
            _updatingUi = true;
            try
            {
                _togEnabled.Checked = cfg.Enabled;
                _rowVoice.Checked = cfg.ShowVoice;
                _rowBackspace.Checked = cfg.ShowBackspace;
                _rowEnter.Checked = cfg.ShowEnter;
                _rowUndo.Checked = cfg.ShowUndo;
                _rowEdit.Checked = cfg.ShowEdit;
                _rowHandle.Checked = cfg.ShowSettingsButton;

                _segOrientation.SelectedIndex = cfg.Orientation == "horizontal" ? 1 : 0;
                if (cfg.SizePreset == "compact") _segSize.SelectedIndex = 0;
                else if (cfg.SizePreset == "large") _segSize.SelectedIndex = 2;
                else _segSize.SelectedIndex = 1;

                _segDisplay.SelectedIndex = cfg.DisplayMode == "auto" ? 1 : 0;
                _segVoiceTrigger.SelectedIndex = cfg.VoiceTriggerMode == "hold" ? 1 : 0;
                _togEdgeSnap.Checked = cfg.EdgeSnap;
                _togIdleDim.Checked = cfg.IdleDimEnabled;
                _togTaskbar.Checked = cfg.ShowTaskbarToggle;
                _sliderOpacity.Value = cfg.Opacity;
                _lblOpacityVal.Text = cfg.Opacity + "%";

                string normLang = Strings.NormalizeLanguage(cfg.Language);
                if (normLang == "zh-CN") _segLanguage.SelectedIndex = 1;
                else if (normLang == "en") _segLanguage.SelectedIndex = 2;
                else _segLanguage.SelectedIndex = 0;

                Strings.SetPreference(normLang);
                ApplyLocalizedText();
            }
            finally
            {
                _updatingUi = false;
            }
        }

        private void OnUiChanged(object sender, EventArgs e)
        {
            if (_updatingUi) return;

            var next = _dock.CurrentConfig;
            next.Enabled = _togEnabled.Checked;
            next.ShowVoice = _rowVoice.Checked;
            next.ShowBackspace = _rowBackspace.Checked;
            next.ShowEnter = _rowEnter.Checked;
            next.ShowUndo = _rowUndo.Checked;
            next.ShowEdit = _rowEdit.Checked;
            next.ShowSettingsButton = _rowHandle.Checked;

            next.Orientation = _segOrientation.SelectedIndex == 1 ? "horizontal" : "vertical";
            if (_segSize.SelectedIndex == 0) next.SizePreset = "compact";
            else if (_segSize.SelectedIndex == 2) next.SizePreset = "large";
            else next.SizePreset = "medium";

            next.DisplayMode = _segDisplay.SelectedIndex == 1 ? "auto" : "always";
            next.VoiceTriggerMode = _segVoiceTrigger.SelectedIndex == 1 ? "hold" : "toggle";
            _rowVoice.SetLabels(
                Strings.T("btn.voice.title"),
                next.VoiceTriggerMode == "hold" ? Strings.T("btn.voice.subHold") : Strings.T("btn.voice.subToggle"));
            _lblSecButtonsHint.Text = next.VoiceTriggerMode == "hold"
                ? Strings.T("sec.buttonsHintHold")
                : Strings.T("sec.buttonsHint");
            next.EdgeSnap = _togEdgeSnap.Checked;
            next.IdleDimEnabled = _togIdleDim.Checked;
            next.ShowTaskbarToggle = _togTaskbar.Checked;
            next.Opacity = _sliderOpacity.Value;
            _lblOpacityVal.Text = next.Opacity + "%";

            string prevLang = next.Language;
            if (_segLanguage.SelectedIndex == 1) next.Language = "zh-CN";
            else if (_segLanguage.SelectedIndex == 2) next.Language = "en";
            else next.Language = "auto";

            bool langChanged = prevLang != next.Language;
            Strings.SetPreference(next.Language);
            _dock.ApplyConfig(next, true);
            if (langChanged)
                ApplyLocalizedText();
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing && _ownedBrandIcon != null)
            {
                if (_ownedBrandIcon != SystemIcons.Application)
                    _ownedBrandIcon.Dispose();
                _ownedBrandIcon = null;
            }
            base.Dispose(disposing);
        }
    }
}
