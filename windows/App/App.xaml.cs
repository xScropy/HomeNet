using System.IO;
using System.Windows;
using HomeNet.Core;
using Forms = System.Windows.Forms;

namespace HomeNet.App;

public partial class App : Application
{
    AppState _state = null!;
    MainWindow? _main;
    WidgetWindow? _widget;
    WidgetWindow? _flyout;
    Forms.NotifyIcon? _tray;
    Mutex? _single;
    EventWaitHandle? _wake;

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        // --data lets tests run beside a real install.
        var dir = Arg(e.Args, "--data") ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "HomeNet");
        var id = "HomeNet-" + Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(Path.GetFullPath(dir).ToLowerInvariant())))[..16];
        _wake = new EventWaitHandle(false, EventResetMode.AutoReset, id + "-wake");
        _single = new Mutex(true, id, out var first);
        if (!first) { _wake.Set(); Shutdown(); return; }
        ThreadPool.RegisterWaitForSingleObject(_wake, (_, _) => Dispatcher.BeginInvoke(ShowMain), null, -1, false);

        _state = new AppState(dir, e.Args.Contains("--offline"));
        _state.ApplyTheme();
        _state.Updated += SyncShell;
        MakeTray();
        SyncShell();
        _state.Start();
        if (!e.Args.Contains("--background")) ShowMain();
    }

    static string? Arg(string[] a, string name) { var i = Array.IndexOf(a, name); return i >= 0 && i + 1 < a.Length ? a[i + 1] : null; }

    void ShowMain()
    {
        if (_main == null) { _main = new MainWindow(_state); _main.Closed += (_, _) => _main = null; }
        _main.Show();
        if (_main.WindowState == WindowState.Minimized) _main.WindowState = WindowState.Normal;
        _main.Activate();
    }

    void MakeTray()
    {
        using var s = GetResourceStream(new Uri("pack://application:,,,/app.ico")).Stream;
        _tray = new Forms.NotifyIcon { Icon = new System.Drawing.Icon(s, Forms.SystemInformation.SmallIconSize), Visible = true };
        _tray.MouseClick += (_, a) => { if (a.Button == Forms.MouseButtons.Left) ToggleFlyout(); };
        _tray.MouseDoubleClick += (_, _) => { _flyout?.Close(); ShowMain(); };
    }

    void SyncShell()
    {
        var t = _state.Text;
        var today = _state.Report(_state.Range(PeriodKind.Day, _state.Today), new(_state.Store.DeviceId)).Total;
        _tray!.Text = $"{t["app"]} · {t["today"]} {t.Size(today.Total)}";
        _tray.ContextMenuStrip?.Dispose();
        var m = new Forms.ContextMenuStrip { RightToLeft = t.Rtl ? Forms.RightToLeft.Yes : Forms.RightToLeft.No };
        m.Items.Add(t["open"], null, (_, _) => ShowMain());
        ((Forms.ToolStripMenuItem)m.Items.Add(t["widget"], null, (_, _) => _state.Set("widget", _state.Widget ? "0" : "1"))).Checked = _state.Widget;
        m.Items.Add(t["exit"], null, (_, _) => Shutdown());
        _tray.ContextMenuStrip = m;

        if (_state.Widget && _widget == null)
        {
            _widget = new WidgetWindow(_state, flyout: false);
            _widget.OpenRequested += ShowMain;
            _widget.Closed += (_, _) => _widget = null;
            _widget.Show();
        }
        else if (!_state.Widget) _widget?.Close();
    }

    void ToggleFlyout()
    {
        if (_flyout != null) { _flyout.Close(); return; }
        _flyout = new WidgetWindow(_state, flyout: true);
        _flyout.OpenRequested += () => { _flyout?.Close(); ShowMain(); };
        _flyout.Closed += (_, _) => _flyout = null;
        _flyout.Show();
        _flyout.Activate();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        if (_tray != null) { _tray.Visible = false; _tray.Dispose(); }
        _state?.Dispose();
        base.OnExit(e);
    }
}
