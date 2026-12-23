using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using HomeNet.Core;

namespace HomeNet.App;

/// <summary>The desktop widget, and the same card as a flyout above the tray.</summary>
public partial class WidgetWindow : Window
{
    readonly AppState _s;
    readonly bool _flyout;
    public event Action? OpenRequested;

    public WidgetWindow(AppState s, bool flyout)
    {
        InitializeComponent();
        (_s, _flyout) = (s, flyout);
        Topmost = flyout;
        ShowActivated = flyout;
        Render();
        s.Updated += Render;
        Closed += (_, _) => s.Updated -= Render;
        SourceInitialized += (_, _) => Prepare();
        Loaded += (_, _) => Place();
        if (flyout) Deactivated += (_, _) => { if (IsLoaded) Close(); };
        MouseLeftButtonDown += OnDown;
    }

    void OnDown(object _, MouseButtonEventArgs e)
    {
        var (x, y) = (Left, Top);
        if (!_flyout)
        {
            DragMove(); // returns when the button is released
            if (Math.Abs(Left - x) + Math.Abs(Top - y) > 3) { _s.WidgetPos = (Left, Top); return; }
        }
        OpenRequested?.Invoke();
    }

    void Place()
    {
        var a = SystemParameters.WorkArea;
        if (_flyout) { Left = _s.Text.Rtl && a.Left == 0 && SystemParameters.PrimaryScreenWidth > a.Width ? 12 : a.Right - Width - 12; Top = a.Bottom - ActualHeight - 12; return; }
        var (x, y) = _s.WidgetPos ?? (a.Right - Width - 24, a.Top + 24);
        // The saved spot may belong to a screen that is no longer connected.
        Left = Math.Clamp(x, SystemParameters.VirtualScreenLeft, SystemParameters.VirtualScreenLeft + SystemParameters.VirtualScreenWidth - Width);
        Top = Math.Clamp(y, SystemParameters.VirtualScreenTop, SystemParameters.VirtualScreenTop + SystemParameters.VirtualScreenHeight - ActualHeight);
    }

    void Prepare()
    {
        var h = new WindowInteropHelper(this).Handle;
        SetWindowLongPtr(h, -20, GetWindowLongPtr(h, -20) | 0x80); // WS_EX_TOOLWINDOW: not in Alt+Tab
        if (!_flyout) HwndSource.FromHwnd(h)!.AddHook(KeepAtBottom);
    }

    IntPtr KeepAtBottom(IntPtr h, int msg, IntPtr w, IntPtr l, ref bool handled)
    {
        if (msg == 0x46) // WM_WINDOWPOSCHANGING
        {
            var p = Marshal.PtrToStructure<WindowPos>(l);
            p.After = 1; p.Flags &= ~4u; // HWND_BOTTOM, clear SWP_NOZORDER
            Marshal.StructureToPtr(p, l, false);
        }
        return IntPtr.Zero;
    }

    void Render()
    {
        var t = _s.Text;
        bool dark = _s.IsDark, alone = _s.Store.Devices().Count(d => !d.Hidden) < 2;
        Brush C(string l, string d) => new SolidColorBrush((Color)ColorConverter.ConvertFromString(dark ? d : l));
        Brush ink = C("#191919", "#efefef"), quiet = C("#666666", "#a8a8a8"), bar = C("#257de0", "#338ced"), track = C("#14000000", "#1FFFFFFF");
        FlowDirection = t.Rtl ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
        Root.Background = C("#F5FFFFFF", "#F0202020");
        Root.BorderBrush = C("#1A0B0B0B", "#1AFFFFFF");
        foreach (var b in new[] { Big, Week, Month }) b.Foreground = ink;
        foreach (var b in new[] { Scope, Updated, BigUnit, WeekL, MonthL }) b.Foreground = quiet;

        var day = _s.Report(_s.Range(PeriodKind.Day, _s.Today));
        var month = _s.Report(_s.Range(PeriodKind.Month, _s.Today));
        Scope.Text = alone ? t["today"] : $"{t["householdTotal"]} · {t["today"]}";
        Updated.Text = _s.LastRead is { } r ? t.Ago(r) : "";
        (Big.Text, BigUnit.Text) = t.Split(day.Total.Total);
        WeekL.Text = t["thisWeek"]; Week.Text = t.Size(_s.Report(_s.Range(PeriodKind.Week, _s.Today)).Total.Total);
        MonthL.Text = t["thisMonth"]; Month.Text = t.Size(month.Total.Total);

        Nets.Children.Clear();
        var top = day.Networks.Take(3).ToList();
        foreach (var n in top)
        {
            var row = new DockPanel { Margin = new(0, 5, 0, 0) };
            var v = new TextBlock { Text = t.Size(n.Bytes.Total), FontSize = 12, Foreground = ink, Margin = new(8, 0, 0, 0) };
            DockPanel.SetDock(v, Dock.Right);
            row.Children.Add(v);
            row.Children.Add(new TextBlock { Text = t.Name(n), FontSize = 12, Foreground = ink, TextTrimming = TextTrimming.CharacterEllipsis });
            Nets.Children.Add(row);
            Nets.Children.Add(MainWindow.Bar(n.Bytes.Total, top[0].Bytes.Total, bar, track, 4));
        }
        System.Windows.Automation.AutomationProperties.SetName(this, $"{t["app"]} {Scope.Text} {Big.Text} {BigUnit.Text}");
    }

    [StructLayout(LayoutKind.Sequential)]
    struct WindowPos { public IntPtr Hwnd, After; public int X, Y, Cx, Cy; public uint Flags; }
    [LibraryImport("user32.dll", EntryPoint = "GetWindowLongPtrW")] private static partial nint GetWindowLongPtr(nint h, int i);
    [LibraryImport("user32.dll", EntryPoint = "SetWindowLongPtrW")] private static partial nint SetWindowLongPtr(nint h, int i, nint v);
}
