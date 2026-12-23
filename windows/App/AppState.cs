using System.IO;
using System.Net.NetworkInformation;
using System.Security.Cryptography;
using System.Windows;
using System.Windows.Threading;
using HomeNet.Core;
using Microsoft.Win32;

namespace HomeNet.App;

/// <summary>Everything the windows share: store, settings and the refresh loop.</summary>
public sealed class AppState : IDisposable
{
    const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    public Store Store { get; }
    public SyncService Sync { get; }
    public string? SyncError { get; private set; }
    public string? ReadError { get; private set; }
    public bool Reading => _reading;
    public DateTimeOffset? LastRead { get; private set; }
    public event Action? Updated;
    readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromMinutes(10) };
    readonly Dispatcher _ui = Dispatcher.CurrentDispatcher;
    readonly HashSet<string> _recent = [];
    DateTimeOffset _lastFull;
    bool _reading, _queued;

    public AppState(string dir, bool offline = false)
    {
        Directory.CreateDirectory(dir);
        Store = new Store(Path.Combine(dir, "homenet.db"), Environment.MachineName);
        Store.Changed += Notify;
        // Windows ties the household secret to this user account.
        Sync = new SyncService(Store, b => ProtectedData.Protect(b, null, DataProtectionScope.CurrentUser), b => ProtectedData.Unprotect(b, null, DataProtectionScope.CurrentUser), discover: !offline);
        _timer.Tick += (_, _) => Refresh();
        NetworkChange.NetworkAddressChanged += OnNetwork;
    }

    public async void Start()
    {
        _timer.Start(); Refresh();
        try { await Sync.StartAsync(); } catch (Exception e) { SyncError = e.Message; Notify(); }
    }
    void OnNetwork(object? s, EventArgs e) => _ui.BeginInvoke(Refresh);

    /// <summary>Store changes can arrive on any thread and in bursts.</summary>
    void Notify()
    {
        if (Interlocked.Exchange(ref _queued, true)) return;
        _ui.BeginInvoke(DispatcherPriority.Background, () => { _queued = false; Updated?.Invoke(); });
    }

    public async void Refresh()
    {
        if (_reading) return;
        _reading = true;
        Notify();
        try
        {
            // Windows takes about a second per saved network, so read all of them only now and then.
            var full = DateTimeOffset.Now - _lastFull > TimeSpan.FromHours(6);
            await Task.Run(() => UsageReader.RefreshAsync(Store, full, _recent));
            if (full) _lastFull = DateTimeOffset.Now;
            ReadError = null;
            LastRead = DateTimeOffset.Now;
            Notify(); // totals first: apps take longer, about a minute the first time
            await Task.Run(() => AppReader.RefreshAsync(Store, TimeZoneInfo.Local));
        }
        catch (Exception e) { ReadError = e.Message; }
        finally { _reading = false; }
        Notify();
    }

    string Get(string k, string d) => Store.GetMeta("set:" + k) ?? d;
    public void Set(string k, string v) { Store.SetMeta("set:" + k, v); Notify(); }

    public string Lang => Get("lang", "ar");
    public string Theme => Get("theme", "system");
    public int MonthStart => int.Parse(Get("monthStart", "1"));
    public DayOfWeek WeekStart => (DayOfWeek)int.Parse(Get("weekStart", "6"));
    public bool DecimalUnits => Get("units", "binary") == "decimal";
    public bool ShareApps => Get("shareApps", "1") == "1";
    public bool Widget => Get("widget", "1") == "1";
    public (double X, double Y)? WidgetPos
    {
        get { var p = Get("widgetPos", "").Split('|'); return p.Length == 2 && double.TryParse(p[0], System.Globalization.CultureInfo.InvariantCulture, out var x) && double.TryParse(p[1], System.Globalization.CultureInfo.InvariantCulture, out var y) ? (x, y) : null; }
        set => Store.SetMeta("set:widgetPos", FormattableString.Invariant($"{value!.Value.X}|{value.Value.Y}"));
    }
    public Text Text => new(Lang, DecimalUnits);

    public bool AutoStart
    {
        get { using var k = Registry.CurrentUser.OpenSubKey(RunKey); return k?.GetValue("HomeNet") != null; }
        set
        {
            using var k = Registry.CurrentUser.CreateSubKey(RunKey);
            if (value) k.SetValue("HomeNet", $"\"{Environment.ProcessPath}\" --background"); else k.DeleteValue("HomeNet", false);
        }
    }

    public void ApplyTheme() => Application.Current.ThemeMode = Theme switch { "light" => ThemeMode.Light, "dark" => ThemeMode.Dark, _ => ThemeMode.System };
    public bool IsDark => Theme == "dark" || (Theme == "system" &&
        Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", "AppsUseLightTheme", 1) is 0);

    public DateOnly Today => Periods.Today(TimeZoneInfo.Local, DateTimeOffset.Now);
    public DayRange Range(PeriodKind k, DateOnly day) => Periods.For(k, day, WeekStart, MonthStart);
    public Report Report(DayRange r, Filter? f = null) => Core.Report.Build(Store, r, TimeZoneInfo.Local, f);

    public void Dispose()
    {
        NetworkChange.NetworkAddressChanged -= OnNetwork;
        _timer.Stop();
        Task.Run(async () => await Sync.DisposeAsync()).Wait(3000);
        Store.Dispose();
    }
}
