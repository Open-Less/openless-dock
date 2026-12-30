using System;
using System.Diagnostics;
using System.Drawing;
using System.Runtime.InteropServices;
using System.Text;

namespace OpenLessDock
{
    /// <summary>
    /// Accurate text-input focus detector combining Windows UI Automation 3 (COM UIAutomationCore.dll,
    /// built into Windows 10/11) and Win32 GetGUIThreadInfo caret inspection.
    /// Rejects non-editable surfaces (desktop icons, read-only browser documents, buttons, sliders,
    /// dropdown selects, readonly inputs) while catching native Edit, RichEdit, terminals, HTML inputs,
    /// textareas, ARIA textboxes, and contenteditable composers (Feishu, Notion, Slack, web chats).
    /// </summary>
    internal static class FocusDetector
    {
        private const int UIA_BoundingRectanglePropertyId = 30001;
        private const int UIA_ProcessIdPropertyId = 30002;
        private const int UIA_ControlTypePropertyId = 30003;
        private const int UIA_IsEnabledPropertyId = 30010;
        private const int UIA_IsPasswordPropertyId = 30019;
        private const int UIA_FrameworkIdPropertyId = 30024;
        private const int UIA_IsTextPatternAvailablePropertyId = 30040;
        private const int UIA_IsValuePatternAvailablePropertyId = 30043;
        private const int UIA_ValueIsReadOnlyPropertyId = 30046;
        private const int UIA_AriaRolePropertyId = 30101;
        private const int UIA_AriaPropertiesPropertyId = 30102;
        private const int UIA_IsTextEditPatternAvailablePropertyId = 30149;

        private const int UIA_TextPatternId = 10014;
        private const int UIA_IsReadOnlyAttributeId = 40015;

        // UIA ControlType IDs
        private const int CT_Edit = 50004;
        private const int CT_Custom = 50025;
        private const int CT_Group = 50026;
        private const int CT_Document = 50030;
        private const int CT_Pane = 50033;

        private static readonly Guid IID_IUIAutomationTextPattern = new Guid("32EBA289-3583-42C9-9C59-3B6D9A1E9B6A");

        [ComImport, Guid("FF48DBA4-60EF-4201-AA87-54103EEF594E")]
        private class CUIAutomation
        {
        }

        [ComImport, InterfaceType(ComInterfaceType.InterfaceIsIUnknown), Guid("30CBE57D-D9D0-452A-AB13-7AC5AC4825EE")]
        private interface IUIAutomation
        {
            int CompareElements(IntPtr el1, IntPtr el2);
            int CompareRuntimeIds(IntPtr r1, IntPtr r2);
            IUIAutomationElement GetRootElement();
            IUIAutomationElement ElementFromHandle(IntPtr hwnd);
            IUIAutomationElement ElementFromPoint(long pt);
            IUIAutomationElement GetFocusedElement();
        }

        [ComImport, InterfaceType(ComInterfaceType.InterfaceIsIUnknown), Guid("D22108AA-8AC5-49A5-837B-37BBB3D7591E")]
        private interface IUIAutomationElement
        {
            void SetFocus();
            void GetRuntimeId(out IntPtr runtimeId);
            void FindFirst();
            void FindAll();
            void FindFirstBuildCache();
            void FindAllBuildCache();
            void BuildUpdatedCache();
            [return: MarshalAs(UnmanagedType.Struct)]
            object GetCurrentPropertyValue(int propertyId);
            [return: MarshalAs(UnmanagedType.Struct)]
            object GetCurrentPropertyValueEx(int propertyId, int ignoreDefaultValue);
            void GetCachedPropertyValue();
            void GetCachedPropertyValueEx();
            [return: MarshalAs(UnmanagedType.IUnknown)]
            object GetCurrentPatternAs(int patternId, ref Guid riid);
            void GetCachedPatternAs();
            [return: MarshalAs(UnmanagedType.IUnknown)]
            object GetCurrentPattern(int patternId);
        }

        [ComImport, InterfaceType(ComInterfaceType.InterfaceIsIUnknown), Guid("32EBA289-3583-42C9-9C59-3B6D9A1E9B6A")]
        private interface IUIAutomationTextPattern
        {
            void RangeFromPoint();
            void RangeFromChild();
            void GetSelection();
            void GetVisibleRanges();
            IUIAutomationTextRange get_DocumentRange();
            int get_SupportedTextSelection();
        }

        [ComImport, InterfaceType(ComInterfaceType.InterfaceIsIUnknown), Guid("A543CC6A-F4AE-494B-8239-C814481187A8")]
        private interface IUIAutomationTextRange
        {
            void Clone();
            void Compare();
            void CompareEndpoints();
            void ExpandToEnclosingUnit();
            void FindAttribute();
            void FindText();
            [return: MarshalAs(UnmanagedType.Struct)]
            object GetAttributeValue(int attrId);
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct GUITHREADINFO
        {
            public int cbSize;
            public uint flags;
            public IntPtr hwndActive;
            public IntPtr hwndFocus;
            public IntPtr hwndCapture;
            public IntPtr hwndMenuOwner;
            public IntPtr hwndMoveSize;
            public IntPtr hwndCaret;
            public NativeInput.RECT rcCaret;
        }

        [DllImport("user32.dll")]
        private static extern bool GetGUIThreadInfo(uint idThread, ref GUITHREADINFO lpgui);

        private static IUIAutomation _uia;
        private static bool _uiaInitFailed;

        public static bool IsEditableFocused(uint ownPid, out Rectangle anchorRect)
        {
            anchorRect = Rectangle.Empty;

            IntPtr fg = NativeInput.GetForegroundWindow();
            if (fg == IntPtr.Zero) return false;

            uint fgPid;
            uint fgTid = NativeInput.GetWindowThreadProcessId(fg, out fgPid);
            if (fgPid == 0 || fgPid == ownPid) return false;

            string fgClass = GetClassNameSafe(fg);
            if (IsShellChromeClass(fgClass))
                return false;

            bool hasWin32Caret = HasActiveWin32Caret(fgTid);

            // Desktop icons expose ValuePattern(IsReadOnly=false) for F2 rename; only treat Desktop
            // as editable when an actual inline rename Edit caret is active.
            if ((fgClass == "Progman" || fgClass == "WorkerW") && !hasWin32Caret)
                return false;

            IUIAutomation uia = GetUia();
            if (uia == null)
                return hasWin32Caret;

            IUIAutomationElement el = null;
            try
            {
                el = uia.GetFocusedElement();
                if (el == null)
                    return hasWin32Caret;

                int elPid = ReadInt(el, UIA_ProcessIdPropertyId, 0);
                if (elPid == (int)ownPid)
                    return false;

                if (!ReadBool(el, UIA_IsEnabledPropertyId, true))
                    return false;

                if (ReadBool(el, UIA_IsPasswordPropertyId, false))
                    return false;

                anchorRect = ReadBoundingRect(el);

                bool hasValue = ReadBool(el, UIA_IsValuePatternAvailablePropertyId, false);
                bool valueReadOnly = hasValue && ReadBool(el, UIA_ValueIsReadOnlyPropertyId, false);
                string ariaRole = ReadString(el, UIA_AriaRolePropertyId).Trim().ToLowerInvariant();
                string ariaProps = ReadString(el, UIA_AriaPropertiesPropertyId).Trim().ToLowerInvariant();

                // 1. Explicit read-only rejections (blocks read-only web pages, readonly inputs/textareas,
                //    focusable readonly divs, and read-only Win32/WPF Edit controls)
                if (valueReadOnly)
                    return false;
                if (ContainsAriaReadOnly(ariaProps))
                    return false;

                int ct = ReadInt(el, UIA_ControlTypePropertyId, 0);
                string fw = ReadString(el, UIA_FrameworkIdPropertyId);
                bool hasText = ReadBool(el, UIA_IsTextPatternAvailablePropertyId, false);
                bool hasTextEdit = ReadBool(el, UIA_IsTextEditPatternAvailablePropertyId, false);
                bool isWeb = string.Equals(fw, "Chrome", StringComparison.OrdinalIgnoreCase)
                    || string.Equals(fw, "Edge", StringComparison.OrdinalIgnoreCase)
                    || !string.IsNullOrEmpty(ariaRole)
                    || !string.IsNullOrEmpty(ariaProps);

                // 2. Explicit writable text input controls
                if (ct == CT_Edit)
                    return true;

                if (ariaRole == "textbox" || ariaRole == "searchbox")
                    return true;

                // 3. Active Win32 caret (Win10/Win11 Notepad, RichEdit, Word, WPS, WeChat/QQ, Qt, Scintilla, F2 rename)
                if (hasWin32Caret)
                    return true;

                // 4. Reject non-text widget ControlTypes (Desktop ListItem, Slider, ComboBox/<select>, Button, Link, Tab, etc.)
                if (ct != CT_Document && ct != CT_Group && ct != CT_Custom && ct != CT_Pane)
                    return false;

                // 5. Web / Electron / WebView2 contenteditable containers (e.g. Feishu, Notion, Slack, web chats)
                if (isWeb)
                {
                    if (!IsAllowedWebEditableRole(ariaRole))
                        return false;
                    // Normal read-only web documents always carry Value.IsReadOnly=true or aria readonly=true (rejected above).
                    // Real contenteditable boxes expose TextEditPattern (or TextPattern + multiline) without readonly=true.
                    if (hasTextEdit)
                        return true;
                    if (hasText && ariaProps.IndexOf("multiline=true", StringComparison.Ordinal) >= 0)
                        return true;
                    return false;
                }

                // 6. Native non-web Documents (Win11 Notepad, CMD, Windows Terminal, Word, WPS, RichEdit)
                if (ct == CT_Document)
                {
                    if (hasTextEdit)
                        return true;
                    if (hasText)
                    {
                        bool? roAttr = TryGetTextDocumentReadOnly(el);
                        if (roAttr.HasValue)
                            return !roAttr.Value;
                    }
                }

                return false;
            }
            catch
            {
                return hasWin32Caret;
            }
            finally
            {
                ReleaseComQuietly(el);
            }
        }

        private static IUIAutomation GetUia()
        {
            if (_uia != null) return _uia;
            if (_uiaInitFailed) return null;
            try
            {
                _uia = (IUIAutomation)new CUIAutomation();
                return _uia;
            }
            catch
            {
                _uiaInitFailed = true;
                return null;
            }
        }

        private static bool HasActiveWin32Caret(uint threadId)
        {
            if (threadId == 0) return false;
            try
            {
                var gti = new GUITHREADINFO();
                gti.cbSize = Marshal.SizeOf(typeof(GUITHREADINFO));
                if (!GetGUIThreadInfo(threadId, ref gti))
                    return false;
                if (gti.hwndCaret == IntPtr.Zero)
                    return false;
                int w = gti.rcCaret.Right - gti.rcCaret.Left;
                int h = gti.rcCaret.Bottom - gti.rcCaret.Top;
                return w > 0 || h > 0;
            }
            catch
            {
                return false;
            }
        }

        private static bool IsShellChromeClass(string cls)
        {
            return cls == "Shell_TrayWnd"
                || cls == "Shell_SecondaryTrayWnd"
                || cls == "NotifyIconOverflowWindow"
                || cls == "TopLevelWindowForOverflowXamlIsland";
        }

        private static bool ContainsAriaReadOnly(string ariaProps)
        {
            if (string.IsNullOrEmpty(ariaProps)) return false;
            return ariaProps.IndexOf("readonly=true", StringComparison.Ordinal) >= 0;
        }

        private static bool IsAllowedWebEditableRole(string role)
        {
            if (string.IsNullOrEmpty(role)) return true;
            return role == "group"
                || role == "generic"
                || role == "presentation"
                || role == "none"
                || role == "paragraph"
                || role == "document"
                || role == "application"
                || role == "textbox"
                || role == "searchbox";
        }

        private static bool? TryGetTextDocumentReadOnly(IUIAutomationElement el)
        {
            object patObj = null;
            IUIAutomationTextRange docRange = null;
            try
            {
                Guid iid = IID_IUIAutomationTextPattern;
                patObj = el.GetCurrentPatternAs(UIA_TextPatternId, ref iid);
                var tp = patObj as IUIAutomationTextPattern;
                if (tp == null) return null;

                docRange = tp.get_DocumentRange();
                if (docRange == null) return null;

                object attr = docRange.GetAttributeValue(UIA_IsReadOnlyAttributeId);
                if (attr is bool)
                    return (bool)attr;
                return null;
            }
            catch
            {
                return null;
            }
            finally
            {
                ReleaseComQuietly(docRange);
                ReleaseComQuietly(patObj);
            }
        }

        private static int ReadInt(IUIAutomationElement el, int propId, int fallback)
        {
            try
            {
                object v = el.GetCurrentPropertyValue(propId);
                if (v is int) return (int)v;
                if (v != null && !(v is DBNull)) return Convert.ToInt32(v);
            }
            catch
            {
            }
            return fallback;
        }

        private static bool ReadBool(IUIAutomationElement el, int propId, bool fallback)
        {
            try
            {
                object v = el.GetCurrentPropertyValue(propId);
                if (v is bool) return (bool)v;
            }
            catch
            {
            }
            return fallback;
        }

        private static string ReadString(IUIAutomationElement el, int propId)
        {
            try
            {
                object v = el.GetCurrentPropertyValue(propId);
                return v as string ?? "";
            }
            catch
            {
                return "";
            }
        }

        private static Rectangle ReadBoundingRect(IUIAutomationElement el)
        {
            try
            {
                var arr = el.GetCurrentPropertyValue(UIA_BoundingRectanglePropertyId) as double[];
                if (arr != null && arr.Length == 4)
                {
                    if (double.IsNaN(arr[0]) || double.IsInfinity(arr[0])
                        || double.IsNaN(arr[2]) || double.IsInfinity(arr[2]))
                        return Rectangle.Empty;
                    return new Rectangle(
                        (int)Math.Round(arr[0]),
                        (int)Math.Round(arr[1]),
                        Math.Max(0, (int)Math.Round(arr[2])),
                        Math.Max(0, (int)Math.Round(arr[3])));
                }
            }
            catch
            {
            }
            return Rectangle.Empty;
        }

        private static string GetClassNameSafe(IntPtr hwnd)
        {
            try
            {
                var sb = new StringBuilder(64);
                NativeInput.GetClassNameW(hwnd, sb, sb.Capacity);
                return sb.ToString();
            }
            catch
            {
                return "";
            }
        }

        private static void ReleaseComQuietly(object comObj)
        {
            if (comObj != null && Marshal.IsComObject(comObj))
            {
                try { Marshal.FinalReleaseComObject(comObj); } catch { }
            }
        }
    }
}
