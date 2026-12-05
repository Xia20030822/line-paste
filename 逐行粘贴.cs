using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("逐行粘贴")]
[assembly: System.Reflection.AssemblyVersion("1.3.0.0")]
[assembly: System.Reflection.AssemblyFileVersion("1.3.0.0")]

namespace LinePaste
{
    internal interface IClipboardPort
    {
        uint Sequence { get; }
        uint Write(string text);
        bool TryRead(out string text, out uint sequence);
    }

    internal sealed class PasteKeyLatch
    {
        private readonly bool[] held = new bool[2], tracked = new bool[2];
        private static int Slot(uint key) { return key == 0x56 ? 0 : key == 0x2D ? 1 : -1; }
        internal bool IsHeld(uint key) { int slot = Slot(key); return slot >= 0 && held[slot]; }
        internal bool Update(uint key, bool down, bool up)
        {
            int slot = Slot(key); if (slot < 0) return false;
            bool suppress = down && held[slot] && tracked[slot];
            if (down) held[slot] = true;
            if (up) { held[slot] = false; tracked[slot] = false; }
            return suppress;
        }
        internal void Mark(uint key) { int slot = Slot(key); if (slot >= 0) tracked[slot] = true; }
        internal bool HasTrackedHeld { get { return (held[0] && tracked[0]) || (held[1] && tracked[1]); } }
        internal void Reset() { Array.Clear(held, 0, held.Length); Array.Clear(tracked, 0, tracked.Length); }
    }

    // Track modifier events directly: game input restrictions can make asynchronous polling unreliable.
    internal sealed class PasteShortcutTracker
    {
        private readonly bool[] keys = new bool[256];
        internal void Reset() { Array.Clear(keys, 0, keys.Length); }
        internal bool Process(uint key, uint scanCode, bool extended, bool down, bool up)
        {
            if (key == 0x11) key = extended ? 0xA3U : 0xA2U;
            if (key == 0x10) key = scanCode == 0x36 ? 0xA1U : 0xA0U;
            if (key == 0x12) key = extended ? 0xA5U : 0xA4U;
            if (key < keys.Length) { if (down) keys[key] = true; if (up) keys[key] = false; }
            bool ctrl = keys[0xA2] || keys[0xA3], shift = keys[0xA0] || keys[0xA1];
            bool alt = keys[0xA4] || keys[0xA5], win = keys[0x5B] || keys[0x5C];
            return down && !alt && !win && ((key == 0x56 && ctrl && !shift) || (key == 0x2D && shift && !ctrl));
        }
    }

    internal static class RawKeyboardReader
    {
        internal static bool Decode(IntPtr buffer, uint size, out Native.RawKeyboard keyboard)
        {
            keyboard = new Native.RawKeyboard();
            int headerSize = Marshal.SizeOf(typeof(Native.RawInputHeader));
            int keyboardSize = Marshal.SizeOf(typeof(Native.RawKeyboard));
            if (buffer == IntPtr.Zero || size < headerSize + keyboardSize) return false;
            Native.RawInputHeader header = (Native.RawInputHeader)Marshal.PtrToStructure(buffer, typeof(Native.RawInputHeader));
            if (header.Type != 1 || header.Size > size || header.Size < headerSize + keyboardSize) return false;
            keyboard = (Native.RawKeyboard)Marshal.PtrToStructure(IntPtr.Add(buffer, headerSize), typeof(Native.RawKeyboard));
            return keyboard.VKey != 0xFF && keyboard.MakeCode != 0xFF;
        }
        internal static bool Read(IntPtr handle, out Native.RawKeyboard keyboard)
        {
            keyboard = new Native.RawKeyboard(); uint size = 0;
            uint headerSize = (uint)Marshal.SizeOf(typeof(Native.RawInputHeader));
            if (Native.GetRawInputData(handle, 0x10000003, IntPtr.Zero, ref size, headerSize) == UInt32.MaxValue || size == 0 || size > 4096) return false;
            IntPtr buffer = Marshal.AllocHGlobal((int)size);
            try
            {
                uint read = Native.GetRawInputData(handle, 0x10000003, buffer, ref size, headerSize);
                return read != UInt32.MaxValue && Decode(buffer, read, out keyboard);
            }
            finally { Marshal.FreeHGlobal(buffer); }
        }
    }

    // Snapshot polling is independent of raw input delivery and low-level hook notifications.
    internal sealed class PolledKeyTransitions
    {
        internal static readonly uint[] KeyCodes = { 0xA2, 0xA3, 0xA0, 0xA1, 0xA4, 0xA5, 0x5B, 0x5C, 0x56, 0x2D };
        private ushort previous;
        internal void Reset() { previous = 0; }
        internal void Apply(ushort mask, Action<uint, bool, bool> changed)
        {
            ushort difference = (ushort)(mask ^ previous);
            previous = mask;
            // Synchronize modifiers first, then V/Insert, to recognize simultaneous samples.
            for (int i = 0; i < KeyCodes.Length; i++)
                if ((difference & (1 << i)) != 0)
                { bool down = (mask & (1 << i)) != 0; changed(KeyCodes[i], down, !down); }
        }
        internal static ushort Capture()
        {
            ushort mask = 0;
            for (int i = 0; i < KeyCodes.Length; i++)
                if (Native.GetAsyncKeyState((int)KeyCodes[i]) < 0) mask |= (ushort)(1 << i);
            return mask;
        }
    }

    // The queue is independent of the UI and native keyboard hook so it can be tested.
    internal sealed class PasteQueue
    {
        private readonly IClipboardPort clipboard;
        internal string[] Lines = new string[0];
        internal int Index;
        internal bool Running, Pending, Consumed, Finished;
        internal uint ExpectedSequence;
        internal string Message = "粘贴文本后，点击“开始”。";
        private int retries;

        internal PasteQueue(IClipboardPort port) { clipboard = port; }
        internal static string[] Split(string text)
        {
            List<string> result = new List<string>();
            foreach (string line in text.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n'))
                if (!String.IsNullOrWhiteSpace(line)) result.Add(line);
            return result.ToArray();
        }
        internal int CountUsed { get { return Lines.Length == 0 ? 0 : Index + (Consumed ? 1 : 0); } }
        internal string Current { get { return Lines.Length == 0 ? "" : Lines[Index]; } }
        internal bool HasQueue { get { return Lines.Length > 0; } }

        internal bool Start(string text)
        {
            string[] items = Split(text);
            if (items.Length == 0) { Message = "请先输入至少一条非空文本。"; return false; }
            uint sequence;
            try { sequence = clipboard.Write(items[0]); }
            catch (Exception e) { Message = "暂时无法写入剪贴板，请稍后重试：" + e.Message; return false; }
            Lines = items; Index = 0; Consumed = Pending = Finished = false;
            ExpectedSequence = sequence; Running = true; retries = 0;
            Message = "第 1 条已复制，请切换到目标软件粘贴。";
            return true;
        }

        // 2 defers content validation to the UI timer, keeping clipboard reads out of the hook.
        internal int BeginPaste(bool allowRead = true)
        {
            if (!Running) return 0;
            if (!allowRead && clipboard.Sequence != ExpectedSequence) return 2;
            if (allowRead && !CheckOwnership()) return Running ? 2 : 0;
            if (Pending) return -1;
            Pending = Consumed = true; retries = 0;
            Message = "已触发第 " + (Index + 1) + " 条粘贴，正在等待目标软件读取。";
            return 1;
        }

        internal bool CheckOwnership()
        {
            if (!Running || clipboard.Sequence == ExpectedSequence) return true;
            string text; uint sequence;
            if (!clipboard.TryRead(out text, out sequence)) return false;
            if (String.Equals(text, Current, StringComparison.Ordinal))
            {
                // Synthesized formats and clipboard managers can change the sequence without changing text.
                ExpectedSequence = sequence;
                return true;
            }
            Running = Pending = false;
            Message = "检测到剪贴板内容被更改，已自动暂停；点击“继续”可恢复队列。";
            return false;
        }

        internal void AdvanceAfterDelay()
        {
            if (!Running || !Pending) return;
            if (!CheckOwnership())
            {
                if (Running) RetryOrPause();
                return;
            }
            if (Index + 1 >= Lines.Length)
            {
                Running = Pending = false; Finished = true;
                Message = "全部 " + Lines.Length + " 条已触发粘贴，已停止；剪贴板保留最后一条。";
                return;
            }
            try
            {
                uint sequence = clipboard.Write(Lines[Index + 1]);
                Index++; ExpectedSequence = sequence; Consumed = Pending = false; retries = 0;
                Message = "第 " + (Index + 1) + " 条已复制，可以继续粘贴。";
            }
            catch (Exception)
            {
                RetryOrPause();
            }
        }

        private void RetryOrPause()
        {
            retries++;
            if (retries >= 20)
            {
                Running = Pending = false;
                Message = "剪贴板持续被占用，已暂停；点击“继续”重试下一条。";
            }
            else Message = "剪贴板正忙，正在重试准备下一条……";
        }

        internal void Pause()
        {
            if (!Running) return;
            Running = Pending = false;
            Message = Consumed ? "已暂停；继续时将准备下一条。" : "已暂停；继续时仍从当前条开始。";
        }
        internal void Resume()
        {
            if (Running || !HasQueue || Finished) return;
            int target = Index + (Consumed ? 1 : 0);
            if (target >= Lines.Length)
            {
                Finished = true; Message = "全部条目已触发粘贴；点击“从头开始”可重新使用。"; return;
            }
            try
            {
                uint sequence = clipboard.Write(Lines[target]);
                Index = target; ExpectedSequence = sequence;
                Running = true; Pending = Consumed = false; retries = 0;
                Message = "第 " + (Index + 1) + " 条已复制，可以继续粘贴。";
            }
            catch (Exception e) { Message = "无法写入剪贴板，请稍后重试：" + e.Message; }
        }
        internal void Reset()
        {
            Running = Pending = Consumed = Finished = false;
            Lines = new string[0]; Index = 0;
            Message = "已结束，可以修改左侧文本后重新开始。";
        }
    }

    internal sealed class WindowsClipboard : IClipboardPort
    {
        private readonly IntPtr owner;
        internal WindowsClipboard(IntPtr ownerWindow) { owner = ownerWindow; }
        public uint Sequence { get { return Native.GetClipboardSequenceNumber(); } }
        public uint Write(string text)
        {
            byte[] bytes = Encoding.Unicode.GetBytes(text + "\0");
            IntPtr memory = Native.GlobalAlloc(0x0002, new UIntPtr((uint)bytes.Length));
            if (memory == IntPtr.Zero) throw new Win32Exception();
            bool opened = false;
            try
            {
                IntPtr pointer = Native.GlobalLock(memory);
                if (pointer == IntPtr.Zero) throw new Win32Exception();
                try { Marshal.Copy(bytes, 0, pointer, bytes.Length); }
                finally { Native.GlobalUnlock(memory); }
                if (!Native.OpenClipboard(owner)) throw new Exception("剪贴板正被其他程序占用");
                opened = true;
                if (!Native.EmptyClipboard()) throw new Win32Exception();
                if (Native.SetClipboardData(13, memory) == IntPtr.Zero) throw new Win32Exception();
                memory = IntPtr.Zero; // Windows owns the allocation after SetClipboardData succeeds.
            }
            finally
            {
                if (opened) Native.CloseClipboard();
                if (memory != IntPtr.Zero) Native.GlobalFree(memory);
            }
            // CloseClipboard can synthesize formats and advance the sequence once more.
            return Sequence;
        }
        public bool TryRead(out string text, out uint sequence)
        {
            text = null; sequence = 0;
            if (!Native.OpenClipboard(owner)) return false;
            try
            {
                if (!Native.IsClipboardFormatAvailable(13)) { sequence = Sequence; return true; }
                IntPtr memory = Native.GetClipboardData(13);
                if (memory == IntPtr.Zero) return false;
                IntPtr pointer = Native.GlobalLock(memory);
                if (pointer == IntPtr.Zero) return false;
                try { text = Marshal.PtrToStringUni(pointer); }
                finally { Native.GlobalUnlock(memory); }
                sequence = Sequence;
                return true;
            }
            finally { Native.CloseClipboard(); }
        }
    }

    internal static class Native
    {
        internal delegate IntPtr HookProc(int code, IntPtr message, IntPtr data);
        [StructLayout(LayoutKind.Sequential)] internal struct KeyData
        { internal uint vkCode, scanCode, flags, time; internal UIntPtr extraInfo; }
        [StructLayout(LayoutKind.Sequential)] internal struct RawInputDevice
        { internal ushort UsagePage, Usage; internal uint Flags; internal IntPtr Target; }
        [StructLayout(LayoutKind.Sequential)] internal struct RawInputHeader
        { internal uint Type, Size; internal IntPtr Device, WParam; }
        [StructLayout(LayoutKind.Sequential)] internal struct RawKeyboard
        { internal ushort MakeCode, Flags, Reserved, VKey; internal uint Message, ExtraInformation; }
        [DllImport("user32.dll", SetLastError=true)] internal static extern bool RegisterRawInputDevices([In] RawInputDevice[] devices, uint count, uint size);
        [DllImport("user32.dll", SetLastError=true)] internal static extern uint GetRawInputData(IntPtr input, uint command, IntPtr data, ref uint size, uint headerSize);
        [DllImport("user32.dll", SetLastError=true)] internal static extern uint GetRegisteredRawInputDevices([Out] RawInputDevice[] devices, ref uint count, uint size);
        [DllImport("user32.dll", SetLastError=true)] internal static extern IntPtr SetWindowsHookEx(int id, HookProc callback, IntPtr module, uint thread);
        [DllImport("user32.dll")] internal static extern bool UnhookWindowsHookEx(IntPtr hook);
        [DllImport("user32.dll")] internal static extern IntPtr CallNextHookEx(IntPtr hook, int code, IntPtr message, IntPtr data);
        [DllImport("kernel32.dll", CharSet=CharSet.Unicode)] internal static extern IntPtr GetModuleHandle(string name);
        [DllImport("user32.dll")] internal static extern short GetAsyncKeyState(int key);
        [DllImport("user32.dll")] internal static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] internal static extern uint GetWindowThreadProcessId(IntPtr window, out uint process);
        [DllImport("kernel32.dll")] internal static extern uint GetCurrentProcessId();
        [DllImport("user32.dll", SetLastError=true)] internal static extern bool RegisterHotKey(IntPtr window, int id, uint modifiers, uint key);
        [DllImport("user32.dll")] internal static extern bool UnregisterHotKey(IntPtr window, int id);
        [DllImport("user32.dll")] internal static extern bool AddClipboardFormatListener(IntPtr window);
        [DllImport("user32.dll")] internal static extern bool RemoveClipboardFormatListener(IntPtr window);
        [DllImport("user32.dll")] internal static extern uint GetClipboardSequenceNumber();
        [DllImport("user32.dll", SetLastError=true)] internal static extern bool OpenClipboard(IntPtr window);
        [DllImport("user32.dll")] internal static extern bool CloseClipboard();
        [DllImport("user32.dll", SetLastError=true)] internal static extern bool EmptyClipboard();
        [DllImport("user32.dll", SetLastError=true)] internal static extern IntPtr SetClipboardData(uint format, IntPtr memory);
        [DllImport("user32.dll")] internal static extern IntPtr GetClipboardData(uint format);
        [DllImport("user32.dll")] internal static extern bool IsClipboardFormatAvailable(uint format);
        [DllImport("kernel32.dll", SetLastError=true)] internal static extern IntPtr GlobalAlloc(uint flags, UIntPtr size);
        [DllImport("kernel32.dll", SetLastError=true)] internal static extern IntPtr GlobalLock(IntPtr memory);
        [DllImport("kernel32.dll")] internal static extern bool GlobalUnlock(IntPtr memory);
        [DllImport("kernel32.dll")] internal static extern IntPtr GlobalFree(IntPtr memory);
    }

    internal sealed class MainForm : Form
    {
        private readonly PasteQueue queue;
        private readonly bool preview;
        private readonly TextBox source = new TextBox();
        private readonly TextBox current = new TextBox();
        private readonly ListBox items = new ListBox();
        private readonly Label status = new Label(), progress = new Label(), sourceCount = new Label(), shortcutNote = new Label(), inputStatus = new Label();
        private readonly Button start = new Button(), pause = new Button(), edit = new Button();
        private readonly NumericUpDown delay = new NumericUpDown();
        private readonly System.Windows.Forms.Timer timer = new System.Windows.Forms.Timer();
        private readonly CheckBox topmost = new CheckBox();
        private readonly ComboBox inputMode = new ComboBox();
        private readonly System.Windows.Forms.Timer diagnosticTimer = new System.Windows.Forms.Timer();
        private System.Threading.Timer pollTimer;
        private readonly PolledKeyTransitions polledKeys = new PolledKeyTransitions();
        private int pollGeneration, pollBusy;
        private long pollSamples;
        private readonly bool elevated = new System.Security.Principal.WindowsPrincipal(System.Security.Principal.WindowsIdentity.GetCurrent())
            .IsInRole(System.Security.Principal.WindowsBuiltInRole.Administrator);
        private IntPtr hook;
        private Native.HookProc callback;
        private readonly PasteKeyLatch keyLatch = new PasteKeyLatch();
        private readonly PasteShortcutTracker shortcuts = new PasteShortcutTracker();
        private bool hotkeyRegistered, clipboardListener;
        private bool rawRegistered, inputsInstalled, inputReady;
        private long keyEvents, pasteEvents;
        private string lastPaste = "尚无";
        private bool deferredPaste;
        private int validationRetries;
        private string[] displayed = new string[0];
        private static readonly Color Ink = Color.FromArgb(27, 42, 58);
        private static readonly Color Teal = Color.FromArgb(0, 116, 111);
        private bool PassiveInput { get { return inputMode.SelectedIndex != 2; } }

        internal MainForm(bool forPreview)
        {
            preview = forPreview;
            Text = "逐行粘贴 v1.3 轮询兼容版"; Size = new Size(1080, 830); MinimumSize = new Size(860, 650);
            StartPosition = FormStartPosition.CenterScreen;
            Font = new Font("Microsoft YaHei UI", 10F);
            BackColor = Color.FromArgb(244, 247, 250); ForeColor = Ink;
            Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
            BuildUi();
            AutoScaleDimensions = new SizeF(96F, 96F);
            AutoScaleMode = AutoScaleMode.Dpi;
            queue = new PasteQueue(preview ? (IClipboardPort)new FakeClipboard() : new WindowsClipboard(Handle));
            inputReady = preview;
            diagnosticTimer.Interval = 250;
            diagnosticTimer.Tick += delegate { UpdateInputStatus(); };
            timer.Tick += delegate
            {
                if (deferredPaste)
                {
                    int result = queue.BeginPaste();
                    if (result == 2 && ++validationRetries < 20) { timer.Interval = 100; return; }
                    deferredPaste = false;
                    if (result == 1) { timer.Interval = (int)delay.Value; RefreshState(); return; }
                    if (result == 2) { queue.Pause(); queue.Message = "剪贴板持续被占用，已暂停；请稍后点击“继续”。"; }
                    timer.Stop(); RefreshState(); return;
                }
                if (PassiveInput && keyLatch.HasTrackedHeld) { timer.Interval = 100; return; }
                queue.AdvanceAfterDelay();
                if (!queue.Pending) timer.Stop(); else timer.Interval = 100;
                RefreshState();
            };
            start.Click += delegate
            {
                timer.Stop(); deferredPaste = false; keyEvents = pasteEvents = 0; lastPaste = "尚无";
                queue.Start(source.Text); RefreshState();
            };
            pause.Click += delegate { TogglePause(); };
            edit.Click += delegate { timer.Stop(); deferredPaste = false; queue.Reset(); RefreshState(); source.Focus(); };
            source.TextChanged += delegate { if (queue != null) RefreshState(); };
            topmost.CheckedChanged += delegate { TopMost = topmost.Checked; };
            inputMode.SelectedIndexChanged += delegate { if (inputsInstalled && !preview) ConfigureInputMode(); };
            Shown += delegate
            {
                Rectangle area = Screen.FromControl(this).WorkingArea;
                Size = new Size(Math.Min(Width, area.Width - 32), Math.Min(Height, area.Height - 32));
                if (!preview) InstallHooks();
            };
            FormClosed += delegate
            {
                timer.Stop(); timer.Dispose(); diagnosticTimer.Stop(); diagnosticTimer.Dispose();
                RemoveInputMode();
                if (hotkeyRegistered) Native.UnregisterHotKey(Handle, 1);
                if (clipboardListener) Native.RemoveClipboardFormatListener(Handle);
            };
            RefreshState();
        }

        private static Label LabelText(string text, float size, bool bold)
        {
            return new Label { Text = text, AutoSize = true, ForeColor = Ink,
                Font = new Font("Microsoft YaHei UI", size, bold ? FontStyle.Bold : FontStyle.Regular),
                Margin = new Padding(0, 0, 0, 8) };
        }
        private static void StyleButton(Button button, string text, bool primary)
        {
            button.Text = text; button.AutoSize = true; button.Height = 40;
            button.Padding = new Padding(12, 4, 12, 4); button.FlatStyle = FlatStyle.Flat;
            button.BackColor = primary ? Teal : Color.White;
            button.ForeColor = primary ? Color.White : Ink;
            button.FlatAppearance.BorderColor = primary ? Teal : Color.FromArgb(200, 210, 220);
            button.Margin = new Padding(0, 0, 10, 0); button.Cursor = Cursors.Hand;
        }
        private void BuildUi()
        {
            TableLayoutPanel root = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(24), ColumnCount = 1, RowCount = 4 };
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, 83));
            root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, 62));
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, 92));
            Controls.Add(root);
            FlowLayoutPanel header = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false, Margin = Padding.Empty };
            header.Controls.Add(LabelText("逐行粘贴", 23, true));
            header.Controls.Add(LabelText("一次导入，每次粘贴一条。按 Ctrl+V 或 Shift+Insert 后，自动准备下一条。", 10, false));
            root.Controls.Add(header, 0, 0);

            TableLayoutPanel body = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 1, Margin = new Padding(0, 5, 0, 12) };
            body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 55));
            body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 45));
            root.Controls.Add(body, 0, 1);
            TableLayoutPanel left = new TableLayoutPanel { Dock = DockStyle.Fill, BackColor = Color.White, Padding = new Padding(16), ColumnCount = 1, RowCount = 4, Margin = new Padding(0, 0, 12, 0) };
            left.RowStyles.Add(new RowStyle(SizeType.Absolute, 32));
            left.RowStyles.Add(new RowStyle(SizeType.Absolute, 28));
            left.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            left.RowStyles.Add(new RowStyle(SizeType.Absolute, 30));
            left.Controls.Add(LabelText("1  粘贴原始文本", 12, true), 0, 0);
            left.Controls.Add(LabelText("每行一条，自动跳过空行，保留行内空格。", 9, false), 0, 1);
            source.Multiline = true; source.AcceptsReturn = true; source.AcceptsTab = true;
            source.ScrollBars = ScrollBars.Both; source.WordWrap = false; source.Dock = DockStyle.Fill;
            source.MaxLength = Int32.MaxValue; source.BorderStyle = BorderStyle.FixedSingle;
            source.Font = new Font("Microsoft YaHei UI", 11); source.Margin = Padding.Empty;
            left.Controls.Add(source, 0, 2);
            sourceCount.Dock = DockStyle.Fill; sourceCount.TextAlign = ContentAlignment.BottomLeft;
            sourceCount.ForeColor = Color.DimGray; left.Controls.Add(sourceCount, 0, 3);
            body.Controls.Add(left, 0, 0);

            TableLayoutPanel right = new TableLayoutPanel { Dock = DockStyle.Fill, BackColor = Color.White, Padding = new Padding(16), ColumnCount = 1, RowCount = 7, Margin = Padding.Empty };
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 32));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 28));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 104));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 31));
            right.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 36));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 43));
            right.Controls.Add(LabelText("2  切换到目标软件，逐条粘贴", 12, true), 0, 0);
            progress.Dock = DockStyle.Fill; progress.ForeColor = Teal; right.Controls.Add(progress, 0, 1);
            current.Multiline = true; current.ReadOnly = true; current.Dock = DockStyle.Fill;
            current.BackColor = Color.FromArgb(238, 248, 247); current.BorderStyle = BorderStyle.None;
            current.Font = new Font("Microsoft YaHei UI", 12); current.ScrollBars = ScrollBars.Vertical;
            current.Margin = new Padding(0, 5, 0, 9); right.Controls.Add(current, 0, 2);
            right.Controls.Add(LabelText("队列预览", 10, true), 0, 3);
            items.Dock = DockStyle.Fill; items.BorderStyle = BorderStyle.FixedSingle;
            items.HorizontalScrollbar = true; items.IntegralHeight = false; items.ItemHeight = 25;
            items.Font = new Font("Microsoft YaHei UI", 10); items.SelectionMode = SelectionMode.One;
            items.TabStop = false; items.Margin = new Padding(0, 0, 0, 8); right.Controls.Add(items, 0, 4);
            FlowLayoutPanel timing = new FlowLayoutPanel { Dock = DockStyle.Fill, WrapContents = false, Margin = Padding.Empty };
            timing.Controls.Add(new Label { Text = "换条等待", AutoSize = true, Padding = new Padding(0, 5, 4, 0) });
            delay.Minimum = 200; delay.Maximum = 5000; delay.Increment = 50; delay.Value = 650;
            delay.Width = 85; delay.Margin = new Padding(0, 0, 5, 0); timing.Controls.Add(delay);
            timing.Controls.Add(new Label { Text = "毫秒", AutoSize = true, Padding = new Padding(0, 5, 0, 0) });
            right.Controls.Add(timing, 0, 5);
            right.Controls.Add(new Label { Text = "请每次短按，等待换条后再粘贴。\n游戏模式不会拦截游戏自身的按键。", Dock = DockStyle.Fill, ForeColor = Color.DimGray, Font = new Font("Microsoft YaHei UI", 9) }, 0, 6);
            body.Controls.Add(right, 1, 0);

            FlowLayoutPanel actions = new FlowLayoutPanel { Dock = DockStyle.Fill, WrapContents = false, Padding = new Padding(0, 10, 0, 0), Margin = Padding.Empty };
            StyleButton(start, "开始", true); StyleButton(pause, "暂停", false); StyleButton(edit, "结束 / 编辑", false);
            actions.Controls.Add(start); actions.Controls.Add(pause); actions.Controls.Add(edit);
            topmost.Text = "窗口置顶"; topmost.AutoSize = true; topmost.Margin = new Padding(8, 10, 0, 0); actions.Controls.Add(topmost);
            inputMode.DropDownStyle = ComboBoxStyle.DropDownList; inputMode.Width = 210;
            inputMode.Items.AddRange(new object[] { "按键轮询（兼容）", "后台按键（Raw Input）", "标准按键（钩子）" });
            inputMode.SelectedIndex = 0; inputMode.Margin = new Padding(12, 7, 0, 0); actions.Controls.Add(inputMode);
            root.Controls.Add(actions, 0, 2);
            TableLayoutPanel footer = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 3, Margin = Padding.Empty };
            footer.RowStyles.Add(new RowStyle(SizeType.Absolute, 31)); footer.RowStyles.Add(new RowStyle(SizeType.Absolute, 28));
            footer.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            status.Dock = DockStyle.Fill; status.TextAlign = ContentAlignment.MiddleLeft; status.ForeColor = Teal;
            footer.Controls.Add(status, 0, 0);
            shortcutNote.Text = "暂停 / 继续：Ctrl+Alt+P    ·    按键触发即计数，请在可输入位置粘贴。";
            shortcutNote.Dock = DockStyle.Fill; shortcutNote.ForeColor = Color.DimGray;
            shortcutNote.Font = new Font("Microsoft YaHei UI", 9); footer.Controls.Add(shortcutNote, 0, 1);
            inputStatus.Dock = DockStyle.Fill; inputStatus.ForeColor = Color.DimGray;
            inputStatus.Font = new Font("Microsoft YaHei UI", 9); footer.Controls.Add(inputStatus, 0, 2);
            root.Controls.Add(footer, 0, 3);
        }

        private void RefreshState()
        {
            string[] lines = queue.HasQueue ? queue.Lines : PasteQueue.Split(source.Text);
            if (!SameLines(displayed, lines))
            {
                items.BeginUpdate(); items.Items.Clear();
                for (int i = 0; i < lines.Length; i++) items.Items.Add((i + 1) + ". " + lines[i]);
                items.EndUpdate(); displayed = lines;
            }
            sourceCount.Text = "共 " + lines.Length + " 条有效文本";
            source.ReadOnly = queue.HasQueue;
            source.BackColor = queue.HasQueue ? Color.FromArgb(248, 250, 252) : Color.White;
            if (queue.HasQueue)
            {
                items.SelectedIndex = queue.Index;
                progress.Text = (queue.Finished ? "已完成" : queue.Running ? (queue.Pending ? "等待换条" : "正在运行") : "已暂停")
                    + "   ·   已触发 " + queue.CountUsed + " / " + lines.Length + " 条";
                current.Text = queue.Current;
            }
            else
            {
                items.SelectedIndex = -1; progress.Text = "尚未开始";
                current.Text = lines.Length == 0 ? "当前条目将在这里显示。" : lines[0];
            }
            status.Text = queue.Message;
            start.Text = queue.HasQueue ? "从头开始" : "开始";
            start.Enabled = inputReady && !queue.Running && lines.Length > 0;
            pause.Text = queue.Running ? "暂停" : "继续";
            pause.Enabled = inputReady && queue.HasQueue && !queue.Finished;
            edit.Enabled = queue.HasQueue;
            delay.Enabled = !queue.Pending;
            inputMode.Enabled = !queue.Running;
            UpdateInputStatus();
        }
        private static bool SameLines(string[] a, string[] b)
        {
            if (Object.ReferenceEquals(a, b)) return true;
            if (a.Length != b.Length) return false;
            for (int i = 0; i < a.Length; i++) if (a[i] != b[i]) return false;
            return true;
        }
        private void TogglePause()
        {
            timer.Stop(); deferredPaste = false; if (queue.Running) queue.Pause(); else queue.Resume(); RefreshState();
        }
        private void InstallHooks()
        {
            inputsInstalled = true;
            ConfigureInputMode(); diagnosticTimer.Start();
            hotkeyRegistered = Native.RegisterHotKey(Handle, 1, 0x4003, 0x50);
            clipboardListener = Native.AddClipboardFormatListener(Handle);
            if (!hotkeyRegistered)
            {
                shortcutNote.Text = "Ctrl+Alt+P 被其他程序占用，请使用窗口内的暂停 / 继续按钮。";
                queue.Message = "Ctrl+Alt+P 已被其他程序占用，请使用窗口内的暂停 / 继续按钮。"; RefreshState();
            }
        }
        private void UpdateInputStatus()
        {
            inputStatus.Text = "权限：" + (elevated ? "管理员" : "普通") + "   ·   "
                + (inputReady ? inputMode.Text : "监听未启用") + "   ·   按键 " + keyEvents + "   ·   粘贴快捷键 " + pasteEvents
                + (inputMode.SelectedIndex == 0 ? "   ·   采样 " + Interlocked.Read(ref pollSamples) : "   ·   最近 " + lastPaste);
        }
        private void RemoveInputMode()
        {
            Interlocked.Increment(ref pollGeneration);
            if (pollTimer != null) { pollTimer.Dispose(); pollTimer = null; }
            if (hook != IntPtr.Zero) { Native.UnhookWindowsHookEx(hook); hook = IntPtr.Zero; }
            if (rawRegistered)
            {
                Native.RegisterRawInputDevices(new Native.RawInputDevice[]
                { new Native.RawInputDevice { UsagePage = 1, Usage = 6, Flags = 1, Target = IntPtr.Zero } },
                    1, (uint)Marshal.SizeOf(typeof(Native.RawInputDevice)));
                rawRegistered = false;
            }
            inputReady = false;
        }
        private void ConfigureInputMode()
        {
            RemoveInputMode(); keyLatch.Reset(); shortcuts.Reset(); polledKeys.Reset();
            Interlocked.Exchange(ref pollSamples, 0);
            keyEvents = pasteEvents = 0; lastPaste = "尚无";
            if (inputMode.SelectedIndex == 0)
            {
                StartPolling(); inputReady = true;
            }
            else if (inputMode.SelectedIndex == 1)
            {
                rawRegistered = Native.RegisterRawInputDevices(new Native.RawInputDevice[]
                { new Native.RawInputDevice { UsagePage = 1, Usage = 6, Flags = 0x100, Target = Handle } },
                    1, (uint)Marshal.SizeOf(typeof(Native.RawInputDevice)));
                inputReady = rawRegistered;
            }
            else
            {
                callback = OnKeyboard;
                hook = Native.SetWindowsHookEx(13, callback, Native.GetModuleHandle(null), 0);
                inputReady = hook != IntPtr.Zero;
            }
            queue.Message = inputReady ? "监听已启用，导入文本后点击“开始”。"
                : "按键监听启用失败：" + new Win32Exception().Message + "；请切换监听模式重试。";
            RefreshState();
        }
        private void StartPolling(Func<ushort> capture = null)
        {
            if (capture == null) capture = PolledKeyTransitions.Capture;
            int generation = pollGeneration; ushort lastMask = 0;
            pollTimer = new System.Threading.Timer(delegate(object ignored)
            {
                if (Interlocked.Exchange(ref pollBusy, 1) != 0) return;
                try
                {
                    if (generation != Volatile.Read(ref pollGeneration)) return;
                    ushort mask = capture();
                    Interlocked.Increment(ref pollSamples);
                    if (mask == lastMask) return;
                    lastMask = mask;
                    BeginInvoke((Action)delegate
                    {
                        if (generation == pollGeneration && !IsDisposed) ProcessSnapshot(mask);
                    });
                }
                catch (InvalidOperationException) { }
                finally { Volatile.Write(ref pollBusy, 0); }
            }, null, 0, 10);
        }
        private void ProcessSnapshot(ushort mask)
        {
            polledKeys.Apply(mask, delegate(uint key, bool down, bool up)
            { ProcessKey(key, 0, key == 0xA3 || key == 0xA5, down, up); });
        }
        private bool ProcessKey(uint key, uint scanCode, bool extended, bool down, bool up)
        {
            if (down) keyEvents++;
            bool paste = shortcuts.Process(key, scanCode, extended, down, up);
            bool held = keyLatch.IsHeld(key);
            if (keyLatch.Update(key, down, up)) return true;
            if (up && PassiveInput && (key == 0x56 || key == 0x2D) && queue.Pending && !deferredPaste)
            { timer.Stop(); timer.Interval = (int)delay.Value; timer.Start(); }
            uint targetProcess;
            Native.GetWindowThreadProcessId(Native.GetForegroundWindow(), out targetProcess);
            if (!paste || (!preview && targetProcess == Native.GetCurrentProcessId())) return false;
            if (held) return queue.Running;
            pasteEvents++; lastPaste = DateTime.Now.ToString("HH:mm:ss");
            if (!queue.Running) return false;
            if (deferredPaste) { keyLatch.Mark(key); return true; }
            int result = queue.BeginPaste(false);
            if (result != 0) keyLatch.Mark(key);
            if (result == 1) { timer.Interval = (int)delay.Value; timer.Start(); }
            if (result == 2)
            { deferredPaste = true; validationRetries = 0; timer.Interval = 100; timer.Start(); }
            BeginInvoke((Action)RefreshState);
            return result == -1;
        }
        private IntPtr OnKeyboard(int code, IntPtr message, IntPtr data)
        {
            try
            {
                if (code >= 0)
                {
                    int msg = message.ToInt32();
                    bool down = msg == 0x100 || msg == 0x104;
                    bool up = msg == 0x101 || msg == 0x105;
                    Native.KeyData key = (Native.KeyData)Marshal.PtrToStructure(data, typeof(Native.KeyData));
                    if (ProcessKey(key.vkCode, key.scanCode, (key.flags & 1) != 0, down, up)) return new IntPtr(1);
                }
            }
            catch
            {
                // A failed callback must never interrupt the user's normal keyboard input.
                queue.Pause();
                if (!IsDisposed && IsHandleCreated) BeginInvoke((Action)RefreshState);
            }
            return Native.CallNextHookEx(hook, code, message, data);
        }
        protected override void WndProc(ref Message message)
        {
            if (queue != null)
            {
                if (message.Msg == 0x00FF && rawRegistered)
                {
                    Native.RawKeyboard key;
                    if (RawKeyboardReader.Read(message.LParam, out key))
                        ProcessKey(key.VKey, key.MakeCode, (key.Flags & 2) != 0, (key.Flags & 1) == 0, (key.Flags & 1) != 0);
                }
                if (message.Msg == 0x0312 && message.WParam.ToInt32() == 1) TogglePause();
                if (message.Msg == 0x031D && queue.Running)
                    BeginInvoke((Action)delegate
                    {
                        // Notifications may arrive while our own clipboard write is still completing.
                        // Validate on a subsequent UI turn, after the expected text/sequence are committed.
                        if (queue.Running)
                        {
                            queue.CheckOwnership();
                            if (!queue.Running) { timer.Stop(); deferredPaste = false; RefreshState(); }
                        }
                    });
            }
            base.WndProc(ref message);
        }
        internal void SavePreview(string path)
        {
            StartPosition = FormStartPosition.Manual; Location = new Point(-20000, -20000); ShowInTaskbar = false;
            source.Text = "一条鱼苦练三年跳龙门，终于跳过去了，发现那边也要上班。\r\n\r\n河豚说自己情绪一直很稳定，只是偶尔会把衣服撑坏。\r\n\r\n两条鱼约好私奔，游了半天又碰见家长，才知道鱼缸是圆的。";
            queue.Start(source.Text); queue.BeginPaste(); queue.AdvanceAfterDelay(); RefreshState();
            Show(); Application.DoEvents(); source.SelectionLength = 0; ActiveControl = pause;
            using (Bitmap bitmap = new Bitmap(Width, Height))
            { DrawToBitmap(bitmap, new Rectangle(0, 0, Width, Height)); bitmap.Save(path); }
            Close();
        }
        internal void RunInputChecks()
        {
            IntPtr window = Handle; // Real WinForms dispatch/timers, isolated fake clipboard, no input injection.
            source.Text = "第一条🐟\n第二条\n第三条";
            queue.Start(source.Text); RefreshState();
            ProcessKey(0x11, 0x1D, false, true, false);
            ProcessKey(0x56, 0x2F, false, true, false);
            Tests.Check(queue.Pending && queue.CountUsed == 1, "UI routes modifier events to the paste queue");
            ProcessKey(0x56, 0x2F, false, false, true);
            ProcessKey(0x11, 0x1D, false, false, true);
            Pump(800);
            Tests.Check(queue.Running && queue.Index == 1 && !queue.Pending, "actual UI timer prepares second item");
            ProcessKey(0x11, 0x1D, true, true, false);
            ProcessKey(0x56, 0x2F, false, true, false);
            Pump(800);
            Tests.Check(queue.Pending && queue.Index == 1, "game mode holds clipboard while paste key remains down");
            long before = pasteEvents;
            ProcessKey(0x56, 0x2F, false, true, false);
            Tests.Check(pasteEvents == before && queue.CountUsed == 2, "auto-repeat never consumes additional queue items");
            ProcessKey(0x56, 0x2F, false, false, true);
            ProcessKey(0x11, 0x1D, true, false, true);
            Pump(800);
            Tests.Check(queue.Index == 2 && !queue.Pending, "key release allows delayed preparation of third item");
            ProcessKey(0x10, 0x36, false, true, false);
            ProcessKey(0x2D, 0x52, true, true, false);
            ProcessKey(0x2D, 0x52, true, false, true);
            ProcessKey(0x10, 0x36, false, false, true);
            Pump(800);
            Tests.Check(queue.Finished && !queue.Running && queue.CountUsed == 3, "Shift+Insert finishes real UI timer workflow");
            Tests.Check(pasteEvents == 3, "diagnostic counter records each independent paste chord once");
            Tests.Check(inputStatus.Text.Contains("粘贴快捷键 3"), "diagnostic label reports received paste chords");
            queue.Start("轮询第一条\n轮询第二条");
            shortcuts.Reset(); keyLatch.Reset(); polledKeys.Reset();
            int simulatedMask = 0;
            StartPolling(delegate { return (ushort)Volatile.Read(ref simulatedMask); });
            try
            {
                Volatile.Write(ref simulatedMask, 0x101); Pump(120);
                Tests.Check(queue.Pending && queue.CountUsed == 1, "worker polling routes sampled Ctrl+V to UI paste queue");
                Tests.Check(Interlocked.Read(ref pollSamples) > 0, "polling heartbeat is independent of keyboard message delivery");
                Pump(700);
                Tests.Check(queue.Pending && queue.Index == 0, "polling mode keeps current clipboard during a held chord");
                Volatile.Write(ref simulatedMask, 0); Pump(800);
                Tests.Check(queue.Index == 1 && !queue.Pending, "sampled key release prepares exactly the next item");
            }
            finally { RemoveInputMode(); }
        }
        private static void Pump(int milliseconds)
        {
            System.Diagnostics.Stopwatch watch = System.Diagnostics.Stopwatch.StartNew();
            while (watch.ElapsedMilliseconds < milliseconds) { Application.DoEvents(); Thread.Sleep(10); }
        }
    }

    internal sealed class FakeClipboard : IClipboardPort
    {
        internal uint Stamp = 10; internal string Text; internal bool Busy; internal int Writes, Reads;
        public uint Sequence { get { return Stamp; } }
        public uint Write(string text)
        {
            if (Busy) throw new Exception("busy");
            Text = text; Writes++; return ++Stamp;
        }
        public bool TryRead(out string text, out uint sequence)
        { Reads++; text = Text; sequence = Stamp; return !Busy; }
    }

    internal static class Tests
    {
        private static int checks;
        internal static void Check(bool condition, string label)
        { checks++; if (!condition) throw new Exception("FAILED: " + label); }
        internal static string Run()
        {
            PolledKeyTransitions polling = new PolledKeyTransitions();
            PasteShortcutTracker sampledKeys = new PasteShortcutTracker();
            int sampleChanges = 0, samplePastes = 0;
            Action<uint, bool, bool> sampled = delegate(uint key, bool down, bool up)
            { sampleChanges++; if (sampledKeys.Process(key, 0, key == 0xA3 || key == 0xA5, down, up)) samplePastes++; };
            polling.Apply(0x101, sampled);
            Check(sampleChanges == 2 && samplePastes == 1, "sampled simultaneous left Ctrl+V is recognized in modifier order");
            polling.Apply(0x101, sampled);
            Check(sampleChanges == 2 && samplePastes == 1, "held polling snapshot does not generate repeated events");
            polling.Apply(0, sampled);
            Check(sampleChanges == 4, "polling emits both key releases");
            polling.Apply(0x102, sampled);
            Check(samplePastes == 2, "sampled right Ctrl+V works after release");
            polling.Apply(0, sampled); polling.Apply(0x208, sampled);
            Check(samplePastes == 3, "sampled right Shift+Insert works");
            polling.Apply(0, sampled); polling.Apply(0x111, sampled);
            Check(samplePastes == 3, "sampled Ctrl+Alt+V is excluded");
            polling.Apply(0, sampled); polling.Apply(0x105, sampled);
            Check(samplePastes == 3, "sampled Ctrl+Shift+V is excluded");
            polling.Reset(); sampledKeys.Reset(); sampleChanges = samplePastes = 0;
            polling.Apply(0x100, sampled);
            Check(sampleChanges == 1 && samplePastes == 0, "polling reset cannot leave a modifier stuck down");
            PasteShortcutTracker keys = new PasteShortcutTracker();
            Check(!keys.Process(0x56, 0x2F, false, true, false), "plain V is not paste");
            keys.Process(0x56, 0x2F, false, false, true);
            Check(!keys.Process(0x11, 0x1D, false, true, false), "left Ctrl alone is not paste");
            Check(keys.Process(0x56, 0x2F, false, true, false), "raw left Ctrl+V works without asynchronous key state");
            keys.Process(0x11, 0x1D, false, false, true);
            Check(!keys.Process(0x56, 0x2F, false, true, false), "Ctrl release clears paste modifier");
            keys.Process(0x11, 0x1D, true, true, false);
            Check(keys.Process(0x56, 0x2F, false, true, false), "raw right Ctrl+V is recognized");
            keys.Process(0x11, 0x1D, false, true, false); keys.Process(0x11, 0x1D, false, false, true);
            Check(keys.Process(0x56, 0x2F, false, true, false), "releasing left Ctrl does not clear held right Ctrl");
            keys.Reset(); keys.Process(0x10, 0x36, false, true, false);
            Check(keys.Process(0x2D, 0x52, true, true, false), "raw right Shift+Insert is recognized");
            keys.Process(0x10, 0x36, false, false, true);
            Check(!keys.Process(0x2D, 0x52, true, true, false), "right Shift release clears modifier");
            keys.Process(0xA0, 0x2A, false, true, false);
            Check(keys.Process(0x2D, 0x52, true, true, false), "hook left Shift+Insert is recognized");
            keys.Process(0xA2, 0x1D, false, true, false);
            Check(!keys.Process(0x56, 0x2F, false, true, false), "Ctrl+Shift+V is excluded");
            Check(!keys.Process(0x2D, 0x52, true, true, false), "Ctrl+Shift+Insert is excluded");
            keys.Reset(); keys.Process(0xA3, 0x1D, true, true, false);
            Check(keys.Process(0x56, 0x2F, false, true, false), "hook right Ctrl+V is recognized");
            keys.Process(0x12, 0x38, true, true, false);
            Check(!keys.Process(0x56, 0x2F, false, true, false), "AltGr+V is not mistaken for paste");
            keys.Process(0x12, 0x38, true, false, true); keys.Process(0x5B, 0x5B, true, true, false);
            Check(!keys.Process(0x56, 0x2F, false, true, false), "Windows-key combo is excluded");
            keys.Reset(); Check(!keys.Process(0x56, 0x2F, false, true, false), "mode reset clears stuck modifiers");
            CheckRawPackets();
            PasteKeyLatch latch = new PasteKeyLatch();
            Check(!latch.Update(0x56, true, false), "first V press is allowed");
            latch.Mark(0x56);
            Check(latch.Update(0x56, true, false), "held tracked V is suppressed even after queue completes");
            Check(!latch.Update(0x2D, true, false), "Insert and V latches are independent");
            latch.Mark(0x2D); Check(latch.Update(0x2D, true, false), "held tracked Insert is suppressed");
            Check(!latch.Update(0x56, false, true) && !latch.IsHeld(0x56), "release clears V latch");
            Check(!latch.Update(0x56, true, false), "next independent V press is allowed");
            Check(!latch.Update(0x41, true, false), "ordinary key is never suppressed");
            Check(latch.HasTrackedHeld, "held Insert keeps game clipboard from advancing during auto-repeat");
            latch.Reset(); Check(!latch.HasTrackedHeld, "mode reset clears tracked repeat latches");
            string[] lines = PasteQueue.Split("  甲  \r\n\r\n\t\n乙\r丙\n🐟");
            Check(lines.Length == 4 && lines[0] == "  甲  " && lines[3] == "🐟", "split CRLF/LF/CR, blanks, spaces, Unicode");
            FakeClipboard c = new FakeClipboard(); PasteQueue q = new PasteQueue(c);
            Check(!q.Start("\r\n \t") && c.Writes == 0, "empty queue does not change clipboard");
            Check(q.Start("甲\n乙\n丙") && c.Text == "甲" && q.CountUsed == 0, "start prepares first item");
            Check(q.BeginPaste() == 1 && c.Text == "甲" && q.CountUsed == 1, "native paste keeps current clipboard during delay");
            Check(q.BeginPaste() == -1 && q.CountUsed == 1, "rapid duplicate paste is suppressed");
            q.AdvanceAfterDelay(); Check(c.Text == "乙" && q.Index == 1 && !q.Pending, "prepare next item after delay");
            q.Pause(); q.AdvanceAfterDelay(); Check(c.Text == "乙" && !q.Running, "pause leaves clipboard alone");
            q.Resume(); Check(c.Text == "乙" && q.Running, "resume before paste retains item");
            q.BeginPaste(); q.Pause(); q.Resume();
            Check(c.Text == "丙" && q.Index == 2 && q.CountUsed == 2, "pause during delay resumes at next item");
            q.BeginPaste(); int writes = c.Writes; q.AdvanceAfterDelay();
            Check(q.Finished && !q.Running && c.Text == "丙" && c.Writes == writes, "end stops and retains last item");
            q.Resume(); Check(!q.Running, "completed queue cannot silently restart");
            q.Start("一\n二"); c.Text = "external"; c.Stamp++;
            Check(q.BeginPaste() == 0 && !q.Running && c.Text == "external", "external copy pauses before paste");
            q.Resume(); Check(c.Text == "一", "explicit resume restores unconsumed item");
            q.BeginPaste(); c.Text = "other"; c.Stamp++; q.AdvanceAfterDelay();
            Check(c.Text == "other" && !q.Running && q.Index == 0, "external copy during delay is never overwritten");
            q.Resume(); Check(c.Text == "二" && q.Index == 1, "resume after consumed item advances");
            q.Start("A\nB"); q.BeginPaste(); c.Busy = true; q.AdvanceAfterDelay();
            Check(q.Pending && q.Index == 0 && c.Text == "A", "busy clipboard retains queue position");
            c.Busy = false; q.AdvanceAfterDelay(); Check(c.Text == "B" && q.Index == 1, "busy clipboard retry succeeds without skip");
            q.Start("A\nB"); q.BeginPaste(); c.Busy = true;
            for (int i = 0; i < 20; i++) q.AdvanceAfterDelay();
            Check(!q.Running && !q.Pending && q.Index == 0, "persistent busy clipboard pauses");
            c.Busy = false; q.Resume(); Check(c.Text == "B" && q.Index == 1, "retry resumes at pending next item");
            q.Reset(); Check(!q.HasQueue && !q.Running && !q.Finished, "reset clears state");
            q.Start("唯一一条"); q.BeginPaste(); q.Pause(); q.Resume();
            Check(q.Finished && c.Text == "唯一一条", "pause on final item completes on resume");
            q.Start("A\nB"); q.BeginPaste(); q.AdvanceAfterDelay();
            q.Start("C\nD"); Check(c.Text == "C" && q.Index == 0 && q.CountUsed == 0, "restart starts from first item");
            c.Busy = true; Check(!q.Start("X\nY") && q.Current == "C", "failed restart preserves existing queue");
            c.Busy = false;
            q.Start("格式转换测试🐟\n下一条"); c.Stamp++;
            Check(q.CheckOwnership() && q.Running && q.ExpectedSequence == c.Stamp,
                "sequence-only change from CloseClipboard or synthesized formats does not pause");
            Check(q.CountUsed == 0 && c.Text == "格式转换测试🐟", "format-only notification never consumes an item");
            c.Stamp++; int reads = c.Reads;
            Check(q.BeginPaste(false) == 2 && c.Reads == reads && q.CountUsed == 0,
                "keyboard hook defers content reads after a sequence change");
            Check(q.BeginPaste() == 1 && q.Pending && q.CountUsed == 1,
                "deferred verification tracks native paste exactly once");
            c.Stamp++;
            Check(q.CheckOwnership() && q.Pending && q.CountUsed == 1,
                "same-text republish during pending paste preserves progress");
            q.AdvanceAfterDelay();
            Check(c.Text == "下一条" && q.Index == 1 && q.Running, "advance succeeds after duplicate clipboard notifications");
            q.Start("临时占用\n后续"); c.Stamp++; c.Busy = true;
            Check(!q.CheckOwnership() && q.Running && !q.Pending, "busy read is not misreported as changed content");
            Check(q.BeginPaste() == 2 && q.CountUsed == 0, "busy deferred validation never counts a paste twice");
            c.Busy = false;
            Check(q.BeginPaste() == 1 && q.CountUsed == 1, "validation recovers when clipboard becomes readable");
            c.Stamp++; c.Busy = true; q.AdvanceAfterDelay();
            Check(q.Pending && q.Running && q.Index == 0, "busy validation during delay does not overwrite clipboard");
            c.Busy = false; q.AdvanceAfterDelay();
            Check(c.Text == "后续" && q.Index == 1, "validation retry prepares exactly the next item");
            q.Start("原文本\n后续"); c.Stamp++; c.Text = null;
            Check(!q.CheckOwnership() && !q.Running && c.Text == null, "copying non-text content still pauses safely");
            q.Resume(); c.Stamp++; c.Text = "真正复制的其他内容";
            Check(q.BeginPaste(false) == 2 && q.Running, "hook leaves external clipboard validation to UI");
            Check(q.BeginPaste() == 0 && !q.Running && c.Text == "真正复制的其他内容",
                "actual external text change is preserved and does pause");
            return "PASS: " + checks + " queue checks; clipboard, Unicode, timing, ownership, pause, resume, busy retries, completion.";
        }
        private static void CheckRawPackets()
        {
            int headerSize = Marshal.SizeOf(typeof(Native.RawInputHeader));
            int size = headerSize + Marshal.SizeOf(typeof(Native.RawKeyboard));
            IntPtr buffer = Marshal.AllocHGlobal(size);
            try
            {
                Native.RawInputHeader header = new Native.RawInputHeader { Type = 1, Size = (uint)size };
                Native.RawKeyboard key = new Native.RawKeyboard { MakeCode = 0x1D, VKey = 0x11, Flags = 2, Message = 0x100 };
                Marshal.StructureToPtr(header, buffer, false);
                Marshal.StructureToPtr(key, IntPtr.Add(buffer, headerSize), false);
                Native.RawKeyboard decoded;
                Check(RawKeyboardReader.Decode(buffer, (uint)size, out decoded) && decoded.VKey == 0x11 && decoded.Flags == 2,
                    "native raw keyboard packet layout and right Ctrl flag");
                Check(!RawKeyboardReader.Decode(buffer, (uint)(size - 1), out decoded), "truncated raw packet is rejected");
                header.Type = 0; Marshal.StructureToPtr(header, buffer, false);
                Check(!RawKeyboardReader.Decode(buffer, (uint)size, out decoded), "mouse packet cannot trigger paste");
                header.Type = 1; header.Size = (uint)size + 1; Marshal.StructureToPtr(header, buffer, false);
                Check(!RawKeyboardReader.Decode(buffer, (uint)size, out decoded), "invalid raw header length is rejected");
                header.Size = (uint)size; Marshal.StructureToPtr(header, buffer, false);
                key.MakeCode = 0xFF; Marshal.StructureToPtr(key, IntPtr.Add(buffer, headerSize), false);
                Check(!RawKeyboardReader.Decode(buffer, (uint)size, out decoded), "keyboard overrun cannot trigger paste");
                Check(!RawKeyboardReader.Decode(IntPtr.Zero, (uint)size, out decoded), "null raw packet is rejected");
                key.MakeCode = 0x2F; key.VKey = 0x56; key.Flags = 1;
                Marshal.StructureToPtr(key, IntPtr.Add(buffer, headerSize), false);
                Check(RawKeyboardReader.Decode(buffer, (uint)size, out decoded) && (decoded.Flags & 1) != 0,
                    "raw key release flag survives decoding");
            }
            finally { Marshal.FreeHGlobal(buffer); }
        }
        internal static string Smoke()
        {
            using (Form form = new Form())
            {
                IntPtr window = form.Handle;
                Check(PolledKeyTransitions.Capture() < 1024, "native key-state snapshot is callable and contains only requested keys");
                bool listener = Native.AddClipboardFormatListener(window);
                Check(listener, "clipboard listener install");
                if (listener) Native.RemoveClipboardFormatListener(window);
                uint deviceSize = (uint)Marshal.SizeOf(typeof(Native.RawInputDevice));
                bool raw = Native.RegisterRawInputDevices(new Native.RawInputDevice[]
                { new Native.RawInputDevice { UsagePage = 1, Usage = 6, Flags = 0x100, Target = window } }, 1, deviceSize);
                Check(raw, "background raw keyboard registration");
                try
                {
                    Native.RawInputDevice[] registered = new Native.RawInputDevice[16]; uint count = 16;
                    uint result = Native.GetRegisteredRawInputDevices(registered, ref count, deviceSize);
                    bool found = false;
                    if (result != UInt32.MaxValue)
                        for (int i = 0; i < result; i++)
                            if (registered[i].UsagePage == 1 && registered[i].Usage == 6 && registered[i].Flags == 0x100 && registered[i].Target == window) found = true;
                    Check(found, "raw keyboard is registered with INPUTSINK and correct target");
                }
                finally
                {
                    if (raw) Native.RegisterRawInputDevices(new Native.RawInputDevice[]
                    { new Native.RawInputDevice { UsagePage = 1, Usage = 6, Flags = 1, Target = IntPtr.Zero } }, 1, deviceSize);
                }
                Native.HookProc callback = delegate(int n, IntPtr w, IntPtr l) { return Native.CallNextHookEx(IntPtr.Zero, n, w, l); };
                IntPtr hook = Native.SetWindowsHookEx(13, callback, Native.GetModuleHandle(null), 0);
                Check(hook != IntPtr.Zero, "native keyboard hook install");
                if (hook != IntPtr.Zero) Native.UnhookWindowsHookEx(hook);
                GC.KeepAlive(callback);
                bool hotkey = Native.RegisterHotKey(window, 99, 0x4003, 0x50);
                if (hotkey) Native.UnregisterHotKey(window, 99);
                return "PASS: background raw keyboard INPUTSINK registration verified; native hook and clipboard listener; Ctrl+Alt+P " + (hotkey ? "available" : "unavailable, window buttons remain available") + "; no clipboard changes.";
            }
        }
        internal static string Ui()
        {
            using (MainForm form = new MainForm(true)) form.RunInputChecks();
            return "PASS: " + checks + " WinForms input/timer integration checks; fake clipboard; no system clipboard writes or keyboard injection.";
        }
    }

    internal static class Program
    {
        [STAThread]
        private static void Main(string[] args)
        {
            Application.EnableVisualStyles(); Application.SetCompatibleTextRenderingDefault(false);
            if (args.Length >= 2 && (args[0] == "--self-test" || args[0] == "--smoke-test" || args[0] == "--ui-test"))
            {
                try { File.WriteAllText(args[1], args[0] == "--self-test" ? Tests.Run() : args[0] == "--ui-test" ? Tests.Ui() : Tests.Smoke(), Encoding.UTF8); }
                catch (Exception e) { File.WriteAllText(args[1], e.ToString(), Encoding.UTF8); Environment.ExitCode = 1; }
                return;
            }
            if (args.Length >= 2 && args[0] == "--preview")
            { using (MainForm form = new MainForm(true)) form.SavePreview(args[1]); return; }
            bool created;
            using (Mutex mutex = new Mutex(true, "Local\\LinePasteQueue_8E10B78D", out created))
            {
                if (!created) { MessageBox.Show("逐行粘贴已经在运行，请切换到已打开的窗口。", "逐行粘贴"); return; }
                Application.Run(new MainForm(false));
            }
        }
    }
}
