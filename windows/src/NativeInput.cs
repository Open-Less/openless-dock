using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.IO.Pipes;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

namespace OpenLessDock
{
    public static class NativeInput
    {
        public const int WS_EX_NOACTIVATE = 0x08000000;
        public const int WS_EX_TOOLWINDOW = 0x00000080;
        public const int WS_EX_TOPMOST = 0x00000008;
        public const int WS_EX_LAYERED = 0x00080000;

        public const int WM_MOUSEACTIVATE = 0x0021;
        public const int MA_NOACTIVATE = 3;
        public const int WM_POINTERUPDATE = 0x0245;
        public const int WM_POINTERDOWN = 0x0246;
        public const int WM_POINTERUP = 0x0247;
        public const int WM_POINTERCAPTURECHANGED = 0x024C;
        public const int PT_TOUCH = 2;
        public const int PT_PEN = 3;
        public const int WM_SETTINGCHANGE = 0x001A;
        public const int WM_DISPLAYCHANGE = 0x007E;
        public const int WM_DPICHANGED = 0x02E0;
        public const int WM_SYSCOMMAND = 0x0112;
        public const int SC_RESTORE = 0xF120;
        public const int SC_MAXIMIZE = 0xF030;
        public const int SW_SHOW = 5;
        public const int SW_RESTORE = 9;

        public const int WM_TABLET_QUERYSYSTEMGESTURESTATUS = 0x02CC;
        public const int TABLET_DISABLE_PRESSANDHOLD = 0x00000001;
        public const int TABLET_DISABLE_PENTAPFEEDBACK = 0x00000008;
        public const int TABLET_DISABLE_PENBARRELFEEDBACK = 0x00000010;
        public const int TABLET_DISABLE_FLICKS = 0x00010000;

        public const ushort VK_BACK = 0x08;
        public const ushort VK_RETURN = 0x0D;
        public const ushort VK_SHIFT = 0x10;
        public const ushort VK_CONTROL = 0x11;
        public const ushort VK_MENU = 0x12;
        public const ushort VK_ESCAPE = 0x1B;
        public const ushort VK_LSHIFT = 0xA0;
        public const ushort VK_RSHIFT = 0xA1;
        public const ushort VK_LCONTROL = 0xA2;
        public const ushort VK_RCONTROL = 0xA3;
        public const ushort VK_LMENU = 0xA4;
        public const ushort VK_RMENU = 0xA5;
        public const ushort VK_LWIN = 0x5B;
        public const ushort VK_RWIN = 0x5C;
        public const ushort VK_Z = 0x5A;

        private const uint INPUT_KEYBOARD = 1;
        private const uint KEYEVENTF_EXTENDEDKEY = 0x0001;
        private const uint KEYEVENTF_KEYUP = 0x0002;
        private const uint MAPVK_VK_TO_VSC = 0;

        private const byte AC_SRC_OVER = 0x00;
        private const byte AC_SRC_ALPHA = 0x01;
        private const int ULW_ALPHA = 0x00000002;

        [StructLayout(LayoutKind.Sequential)]
        private struct INPUT
        {
            public uint type;
            public InputUnion U;
        }

        [StructLayout(LayoutKind.Explicit)]
        private struct InputUnion
        {
            [FieldOffset(0)]
            public MOUSEINPUT mi;
            [FieldOffset(0)]
            public KEYBDINPUT ki;
            [FieldOffset(0)]
            public HARDWAREINPUT hi;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct MOUSEINPUT
        {
            public int dx;
            public int dy;
            public uint mouseData;
            public uint dwFlags;
            public uint time;
            public IntPtr dwExtraInfo;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct KEYBDINPUT
        {
            public ushort wVk;
            public ushort wScan;
            public uint dwFlags;
            public uint time;
            public IntPtr dwExtraInfo;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct HARDWAREINPUT
        {
            public uint uMsg;
            public ushort wParamL;
            public ushort wParamH;
        }

        [StructLayout(LayoutKind.Sequential)]
        public struct POINT
        {
            public int X;
            public int Y;
            public POINT(int x, int y) { X = x; Y = y; }
        }

        [StructLayout(LayoutKind.Sequential)]
        public struct SIZE
        {
            public int CX;
            public int CY;
            public SIZE(int cx, int cy) { CX = cx; CY = cy; }
        }

        [StructLayout(LayoutKind.Sequential)]
        public struct RECT
        {
            public int Left;
            public int Top;
            public int Right;
            public int Bottom;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct MONITORINFO
        {
            public int cbSize;
            public RECT rcMonitor;
            public RECT rcWork;
            public uint dwFlags;
        }

        private const uint MONITOR_DEFAULTTOPRIMARY = 0x00000001;
        private const uint MONITOR_DEFAULTTONEAREST = 0x00000002;
        private const uint SPI_GETWORKAREA = 0x0030;
        private const int SM_CXSCREEN = 0;
        private const int SM_CYSCREEN = 1;

        [StructLayout(LayoutKind.Sequential, Pack = 1)]
        private struct BLENDFUNCTION
        {
            public byte BlendOp;
            public byte BlendFlags;
            public byte SourceConstantAlpha;
            public byte AlphaFormat;
        }

        [DllImport("user32.dll")]
        public static extern bool SetProcessDPIAware();

        [DllImport("user32.dll", SetLastError = true)]
        private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

        [DllImport("user32.dll")]
        private static extern uint MapVirtualKeyW(uint uCode, uint uMapType);

        [DllImport("user32.dll", SetLastError = true)]
        private static extern IntPtr GetDC(IntPtr hWnd);

        [DllImport("user32.dll")]
        private static extern int ReleaseDC(IntPtr hWnd, IntPtr hDC);

        [DllImport("gdi32.dll", SetLastError = true)]
        private static extern IntPtr CreateCompatibleDC(IntPtr hDC);

        [DllImport("gdi32.dll", SetLastError = true)]
        private static extern bool DeleteDC(IntPtr hdc);

        [DllImport("gdi32.dll")]
        private static extern IntPtr SelectObject(IntPtr hDC, IntPtr hObject);

        [DllImport("gdi32.dll", SetLastError = true)]
        private static extern bool DeleteObject(IntPtr hObject);

        [DllImport("user32.dll", SetLastError = true)]
        private static extern bool UpdateLayeredWindow(
            IntPtr hwnd,
            IntPtr hdcDst,
            ref POINT pptDst,
            ref SIZE psize,
            IntPtr hdcSrc,
            ref POINT pptSrc,
            int crKey,
            ref BLENDFUNCTION pblend,
            int dwFlags);

        [DllImport("gdi32.dll")]
        private static extern int GetDeviceCaps(IntPtr hdc, int nIndex);

        public delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

        [DllImport("user32.dll")]
        public static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);

        [DllImport("user32.dll")]
        public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

        [DllImport("user32.dll")]
        public static extern bool IsWindowVisible(IntPtr hWnd);

        [DllImport("user32.dll")]
        public static extern bool IsIconic(IntPtr hWnd);

        [DllImport("user32.dll", SetLastError = true)]
        public static extern bool DestroyIcon(IntPtr hIcon);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        public static extern int GetWindowTextW(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

        [DllImport("user32.dll")]
        public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);

        [DllImport("user32.dll")]
        public static extern bool SetForegroundWindow(IntPtr hWnd);

        [DllImport("user32.dll")]
        public static extern IntPtr GetForegroundWindow();

        [DllImport("user32.dll")]
        public static extern bool AttachThreadInput(uint idAttach, uint idAttachTo, bool fAttach);

        [DllImport("kernel32.dll")]
        public static extern uint GetCurrentThreadId();

        [DllImport("user32.dll")]
        public static extern bool BringWindowToTop(IntPtr hWnd);

        [DllImport("user32.dll")]
        public static extern bool SetWindowPos(IntPtr hWnd, IntPtr hWndInsertAfter, int X, int Y, int cx, int cy, uint uFlags);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        public static extern IntPtr FindWindowW(string lpClassName, string lpWindowName);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        public static extern IntPtr FindWindowExW(IntPtr hwndParent, IntPtr hwndChildAfter, string lpszClass, string lpszWindow);

        [DllImport("user32.dll")]
        public static extern int GetWindowLongW(IntPtr hWnd, int nIndex);

        [DllImport("user32.dll")]
        public static extern IntPtr GetWindow(IntPtr hWnd, uint uCmd);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        public static extern int GetClassNameW(IntPtr hWnd, StringBuilder lpClassName, int nMaxCount);

        [DllImport("user32.dll")]
        public static extern bool GetPointerType(uint pointerId, out int pointerType);

        [DllImport("user32.dll")]
        public static extern IntPtr GetMessageExtraInfo();

        public static bool IsTouchSynthesizedMouseMessage()
        {
            long extra = GetMessageExtraInfo().ToInt64();
            return (extra & 0xFFFFFF00L) == 0xFF515700L;
        }

        public const int GWL_EXSTYLE = -20;
        public const uint GW_HWNDPREV = 3;
        public const uint SWP_NOOWNERZORDER = 0x0200;
        public const uint SWP_NOSENDCHANGING = 0x0400;

        [DllImport("user32.dll")]
        private static extern IntPtr MonitorFromWindow(IntPtr hwnd, uint dwFlags);

        [DllImport("user32.dll")]
        private static extern IntPtr MonitorFromPoint(POINT pt, uint dwFlags);

        [DllImport("user32.dll", CharSet = CharSet.Auto)]
        private static extern bool GetMonitorInfo(IntPtr hMonitor, ref MONITORINFO lpmi);

        [DllImport("user32.dll", SetLastError = true)]
        private static extern bool SystemParametersInfo(uint uiAction, uint uiParam, out RECT pvParam, uint fWinIni);

        [DllImport("user32.dll")]
        private static extern int GetSystemMetrics(int nIndex);

        public static void GetLiveMonitorRects(IntPtr hwnd, out Rectangle monitorBounds, out Rectangle workArea)
        {
            try
            {
                IntPtr hMon = hwnd != IntPtr.Zero
                    ? MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST)
                    : MonitorFromPoint(new POINT(0, 0), MONITOR_DEFAULTTOPRIMARY);
                if (hMon == IntPtr.Zero)
                    hMon = MonitorFromPoint(new POINT(0, 0), MONITOR_DEFAULTTOPRIMARY);

                var info = new MONITORINFO();
                info.cbSize = Marshal.SizeOf(typeof(MONITORINFO));
                if (hMon != IntPtr.Zero && GetMonitorInfo(hMon, ref info))
                {
                    monitorBounds = Rectangle.FromLTRB(info.rcMonitor.Left, info.rcMonitor.Top, info.rcMonitor.Right, info.rcMonitor.Bottom);
                    workArea = Rectangle.FromLTRB(info.rcWork.Left, info.rcWork.Top, info.rcWork.Right, info.rcWork.Bottom);
                    if (monitorBounds.Width > 0 && monitorBounds.Height > 0 && workArea.Width > 0 && workArea.Height > 0)
                        return;
                }
            }
            catch
            {
            }

            // Direct Win32 fallback (never relies on stale WinForms Screen cache)
            int w = Math.Max(320, GetSystemMetrics(SM_CXSCREEN));
            int h = Math.Max(320, GetSystemMetrics(SM_CYSCREEN));
            monitorBounds = new Rectangle(0, 0, w, h);
            RECT wr;
            if (SystemParametersInfo(SPI_GETWORKAREA, 0, out wr, 0) && wr.Right > wr.Left && wr.Bottom > wr.Top)
                workArea = Rectangle.FromLTRB(wr.Left, wr.Top, wr.Right, wr.Bottom);
            else
                workArea = monitorBounds;
        }

        public static void GetLiveMonitorRectsAtPoint(Point pt, out Rectangle monitorBounds, out Rectangle workArea)
        {
            try
            {
                IntPtr hMon = MonitorFromPoint(new POINT(pt.X, pt.Y), MONITOR_DEFAULTTONEAREST);
                var info = new MONITORINFO();
                info.cbSize = Marshal.SizeOf(typeof(MONITORINFO));
                if (hMon != IntPtr.Zero && GetMonitorInfo(hMon, ref info))
                {
                    monitorBounds = Rectangle.FromLTRB(info.rcMonitor.Left, info.rcMonitor.Top, info.rcMonitor.Right, info.rcMonitor.Bottom);
                    workArea = Rectangle.FromLTRB(info.rcWork.Left, info.rcWork.Top, info.rcWork.Right, info.rcWork.Bottom);
                    if (monitorBounds.Width > 0 && monitorBounds.Height > 0 && workArea.Width > 0 && workArea.Height > 0)
                        return;
                }
            }
            catch
            {
            }
            GetLiveMonitorRects(IntPtr.Zero, out monitorBounds, out workArea);
        }

        public static void GetLivePrimaryMonitorRects(out Rectangle monitorBounds, out Rectangle workArea)
        {
            GetLiveMonitorRects(IntPtr.Zero, out monitorBounds, out workArea);
        }

        public static readonly IntPtr HWND_TOPMOST = new IntPtr(-1);
        public static readonly IntPtr HWND_NOTOPMOST = new IntPtr(-2);
        public const uint SWP_NOMOVE = 0x0002;
        public const uint SWP_NOSIZE = 0x0001;
        public const uint SWP_NOACTIVATE = 0x0010;
        public const uint SWP_SHOWWINDOW = 0x0040;

        public static void EnsureTopMost(IntPtr hwnd)
        {
            if (hwnd == IntPtr.Zero) return;
            SetWindowPos(hwnd, HWND_TOPMOST, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_NOOWNERZORDER);
        }

        public static bool HasTopMostFlag(IntPtr hwnd)
        {
            if (hwnd == IntPtr.Zero) return false;
            return (GetWindowLongW(hwnd, GWL_EXSTYLE) & WS_EX_TOPMOST) != 0;
        }

        [DllImport("user32.dll")]
        public static extern bool GetWindowRect(IntPtr hWnd, out RECT lpRect);

        /// <summary>
        /// On classic Windows 10 taskbar (no Win11 XAML DesktopWindowContentBridge), returns the right edge
        /// of the empty taskbar area to the left of both News &amp; Interests and TrayNotifyWnd (^ chevron + tray).
        /// </summary>
        public static bool TryGetWin10TaskbarClearRightEdge(Rectangle monitorBounds, out int clearRight)
        {
            clearRight = 0;
            try
            {
                IntPtr tray = FindWindowW("Shell_TrayWnd", null);
                if (tray == IntPtr.Zero) return false;

                // Windows 11 uses a full-width XAML DesktopWindowContentBridge; keep Win11's tuned relative offset
                IntPtr win11Bridge = FindWindowExW(tray, IntPtr.Zero, "Windows.UI.Composition.DesktopWindowContentBridge", null);
                if (win11Bridge != IntPtr.Zero) return false;

                int limit = monitorBounds.Right;
                bool found = false;

                IntPtr notify = FindWindowExW(tray, IntPtr.Zero, "TrayNotifyWnd", null);
                RECT rNotify;
                if (notify != IntPtr.Zero && GetWindowRect(notify, out rNotify) && rNotify.Left > monitorBounds.Left + 180)
                {
                    limit = Math.Min(limit, rNotify.Left);
                    found = true;
                }

                // On Win10 with News & Interests, ReBarWindow32 ends right before the weather/stocks widget!
                IntPtr rebar = FindWindowExW(tray, IntPtr.Zero, "ReBarWindow32", null);
                RECT rRebar;
                if (rebar != IntPtr.Zero && GetWindowRect(rebar, out rRebar)
                    && rRebar.Right > monitorBounds.Left + 240
                    && rRebar.Right < limit)
                {
                    limit = rRebar.Right;
                    found = true;
                }

                if (found && limit > monitorBounds.Left + 200 && limit < monitorBounds.Right)
                {
                    clearRight = limit;
                    return true;
                }
            }
            catch
            {
            }
            return false;
        }

        public static bool IsWindowCoveredByOtherTopMost(IntPtr hwnd, uint ownPid)
        {
            if (hwnd == IntPtr.Zero) return false;
            if (!HasTopMostFlag(hwnd)) return true;

            RECT myRect;
            bool hasMyRect = GetWindowRect(hwnd, out myRect);

            IntPtr cur = GetWindow(hwnd, GW_HWNDPREV);
            int guard = 0;
            while (cur != IntPtr.Zero && guard < 48)
            {
                guard++;
                if (IsWindowVisible(cur))
                {
                    uint pid;
                    GetWindowThreadProcessId(cur, out pid);
                    if (pid != ownPid)
                    {
                        RECT r;
                        if (GetWindowRect(cur, out r))
                        {
                            int w = r.Right - r.Left;
                            int h = r.Bottom - r.Top;
                            // Skip 1x1 invisible OS helper windows (e.g. ThumbnailDeviceHelperWnd)
                            if (w > 16 && h > 16)
                            {
                                var cls = new StringBuilder(64);
                                GetClassNameW(cur, cls, cls.Capacity);
                                string c = cls.ToString();
                                // Never fight ephemeral menus, tooltips, or DWM shadow helpers
                                if (c != "#32768" && c != "tooltips_class32" && c != "SysShadow" && c != "ThumbnailDeviceHelperWnd")
                                {
                                    bool overlaps = !hasMyRect
                                        || (r.Left < myRect.Right && r.Right > myRect.Left && r.Top < myRect.Bottom && r.Bottom > myRect.Top);
                                    if (overlaps || (GetWindowLongW(cur, GWL_EXSTYLE) & WS_EX_TOPMOST) != 0)
                                        return true;
                                }
                            }
                        }
                    }
                }
                cur = GetWindow(cur, GW_HWNDPREV);
            }
            return false;
        }

        public static void BringWindowToFront(IntPtr hwnd)
        {
            if (hwnd == IntPtr.Zero) return;
            IntPtr fg = GetForegroundWindow();
            uint dummy;
            uint fgTid = fg != IntPtr.Zero ? GetWindowThreadProcessId(fg, out dummy) : 0;
            uint targetTid = GetWindowThreadProcessId(hwnd, out dummy);
            uint myTid = GetCurrentThreadId();
            bool attachedFg = false;
            bool attachedTarget = false;
            try
            {
                if (fgTid != 0 && fgTid != myTid)
                    attachedFg = AttachThreadInput(myTid, fgTid, true);
                if (targetTid != 0 && targetTid != myTid && targetTid != fgTid)
                    attachedTarget = AttachThreadInput(myTid, targetTid, true);

                if (IsIconic(hwnd))
                    ShowWindow(hwnd, SW_RESTORE);
                else if (!IsWindowVisible(hwnd))
                    ShowWindow(hwnd, SW_SHOW);

                // Reliable Windows 11 z-order promotion without leaving window pinned topmost
                SetWindowPos(hwnd, HWND_TOPMOST, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_SHOWWINDOW);
                SetWindowPos(hwnd, HWND_NOTOPMOST, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_SHOWWINDOW);
                BringWindowToTop(hwnd);
                SetForegroundWindow(hwnd);
            }
            finally
            {
                if (attachedTarget) AttachThreadInput(myTid, targetTid, false);
                if (attachedFg) AttachThreadInput(myTid, fgTid, false);
            }
        }

        public static float GetSystemDpiScale()
        {
            IntPtr hdc = GetDC(IntPtr.Zero);
            try
            {
                int dpi = GetDeviceCaps(hdc, 88); // LOGPIXELSX
                if (dpi <= 0) return 1.0f;
                return dpi / 96.0f;
            }
            finally
            {
                if (hdc != IntPtr.Zero) ReleaseDC(IntPtr.Zero, hdc);
            }
        }

        public static void SetLayeredBitmap(IntPtr hwnd, Bitmap bitmap, Point location, byte opacity)
        {
            if (hwnd == IntPtr.Zero || bitmap == null) return;

            IntPtr screenDc = GetDC(IntPtr.Zero);
            IntPtr memDc = CreateCompatibleDC(screenDc);
            IntPtr hBitmap = IntPtr.Zero;
            IntPtr oldBitmap = IntPtr.Zero;
            try
            {
                hBitmap = bitmap.GetHbitmap(Color.FromArgb(0));
                oldBitmap = SelectObject(memDc, hBitmap);

                var size = new SIZE(bitmap.Width, bitmap.Height);
                var src = new POINT(0, 0);
                var dst = new POINT(location.X, location.Y);
                var blend = new BLENDFUNCTION
                {
                    BlendOp = AC_SRC_OVER,
                    BlendFlags = 0,
                    SourceConstantAlpha = opacity,
                    AlphaFormat = AC_SRC_ALPHA
                };

                UpdateLayeredWindow(hwnd, screenDc, ref dst, ref size, memDc, ref src, 0, ref blend, ULW_ALPHA);
            }
            finally
            {
                if (oldBitmap != IntPtr.Zero) SelectObject(memDc, oldBitmap);
                if (hBitmap != IntPtr.Zero) DeleteObject(hBitmap);
                if (memDc != IntPtr.Zero) DeleteDC(memDc);
                if (screenDc != IntPtr.Zero) ReleaseDC(IntPtr.Zero, screenDc);
            }
        }

        public static bool SendKeyTap(ushort vk)
        {
            var inputs = new INPUT[2];
            inputs[0] = MakeKeyInput(vk, false);
            inputs[1] = MakeKeyInput(vk, true);
            uint sent = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf(typeof(INPUT)));
            return sent == (uint)inputs.Length;
        }

        public static bool SendCombo(ushort[] modifiers, ushort primaryVk)
        {
            var list = new List<INPUT>();
            if (modifiers != null)
            {
                for (int i = 0; i < modifiers.Length; i++)
                    list.Add(MakeKeyInput(modifiers[i], false));
            }
            list.Add(MakeKeyInput(primaryVk, false));
            list.Add(MakeKeyInput(primaryVk, true));
            if (modifiers != null)
            {
                for (int i = modifiers.Length - 1; i >= 0; i--)
                    list.Add(MakeKeyInput(modifiers[i], true));
            }

            var arr = list.ToArray();
            uint sent = SendInput((uint)arr.Length, arr, Marshal.SizeOf(typeof(INPUT)));
            return sent == (uint)arr.Length;
        }

        public static bool SendShortcutNames(string primaryName, string[] modifierNames)
        {
            ushort primary;
            if (!TryMapKeyName(primaryName, out primary))
                return false;

            var mods = new List<ushort>();
            if (modifierNames != null)
            {
                for (int i = 0; i < modifierNames.Length; i++)
                {
                    ushort modVk;
                    if (TryMapModifierName(modifierNames[i], out modVk))
                        mods.Add(modVk);
                }
            }
            return SendCombo(mods.ToArray(), primary);
        }

        private static INPUT MakeKeyInput(ushort vk, bool keyUp)
        {
            uint flags = keyUp ? KEYEVENTF_KEYUP : 0;
            if (IsExtendedKey(vk))
                flags |= KEYEVENTF_EXTENDEDKEY;
            ushort scan = (ushort)MapVirtualKeyW(vk, MAPVK_VK_TO_VSC);
            var input = new INPUT();
            input.type = INPUT_KEYBOARD;
            input.U.ki.wVk = vk;
            input.U.ki.wScan = scan;
            input.U.ki.dwFlags = flags;
            input.U.ki.time = 0;
            input.U.ki.dwExtraInfo = IntPtr.Zero;
            return input;
        }

        private static bool IsExtendedKey(ushort vk)
        {
            return vk == VK_RMENU
                || vk == VK_RCONTROL
                || vk == VK_LWIN
                || vk == VK_RWIN
                || (vk >= 0x21 && vk <= 0x2E);
        }

        private static bool TryMapModifierName(string name, out ushort vk)
        {
            vk = 0;
            if (string.IsNullOrEmpty(name)) return false;
            string n = name.Trim().ToLowerInvariant();
            if (n == "ctrl" || n == "control") { vk = VK_CONTROL; return true; }
            if (n == "alt" || n == "option") { vk = VK_MENU; return true; }
            if (n == "shift") { vk = VK_SHIFT; return true; }
            if (n == "win" || n == "meta" || n == "cmd" || n == "super") { vk = VK_LWIN; return true; }
            return false;
        }

        private static bool TryMapKeyName(string name, out ushort vk)
        {
            vk = 0;
            if (string.IsNullOrEmpty(name)) return false;
            string n = name.Trim().ToLowerInvariant();
            switch (n)
            {
                case "rightalt":
                case "rightoption":
                    vk = VK_RMENU; return true;
                case "leftalt":
                case "leftoption":
                    vk = VK_LMENU; return true;
                case "rightcontrol":
                case "rightctrl":
                    vk = VK_RCONTROL; return true;
                case "leftcontrol":
                case "leftctrl":
                    vk = VK_LCONTROL; return true;
                case "rightshift":
                    vk = VK_RSHIFT; return true;
                case "leftshift":
                case "shift":
                    vk = VK_LSHIFT; return true;
                case "escape":
                case "esc":
                    vk = VK_ESCAPE; return true;
                case "enter":
                case "return":
                    vk = VK_RETURN; return true;
                case "backspace":
                    vk = VK_BACK; return true;
                case "space":
                    vk = 0x20; return true;
            }
            if (n.Length == 1)
            {
                char c = char.ToUpperInvariant(n[0]);
                if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))
                {
                    vk = (ushort)c;
                    return true;
                }
            }
            return false;
        }
    }

    public static class IpcChannel
    {
        public const string PipeName = "OpenLessDock_IPC_v1";

        public static bool SendCommand(string command)
        {
            try
            {
                using (var client = new NamedPipeClientStream(".", PipeName, PipeDirection.Out))
                {
                    client.Connect(700);
                    byte[] data = Encoding.UTF8.GetBytes(command ?? "show");
                    client.Write(data, 0, data.Length);
                    client.Flush();
                    return true;
                }
            }
            catch
            {
                return false;
            }
        }

        public static void StartServer(Action<string> onCommand, ManualResetEvent stopEvent)
        {
            var thread = new Thread(delegate()
            {
                while (!stopEvent.WaitOne(0))
                {
                    try
                    {
                        using (var server = new NamedPipeServerStream(
                            PipeName,
                            PipeDirection.In,
                            1,
                            PipeTransmissionMode.Byte,
                            PipeOptions.Asynchronous))
                        {
                            var asyncResult = server.BeginWaitForConnection(null, null);
                            int signaled = WaitHandle.WaitAny(new WaitHandle[] { stopEvent, asyncResult.AsyncWaitHandle });
                            if (signaled == 0) break;
                            server.EndWaitForConnection(asyncResult);
                            using (var reader = new StreamReader(server, Encoding.UTF8))
                            {
                                string cmd = reader.ReadToEnd().Trim();
                                if (!string.IsNullOrEmpty(cmd) && onCommand != null)
                                    onCommand(cmd);
                            }
                        }
                    }
                    catch
                    {
                        Thread.Sleep(200);
                    }
                }
            });
            thread.IsBackground = true;
            thread.Name = "OpenLessDockIpc";
            thread.Start();
        }
    }
}
