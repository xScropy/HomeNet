using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Data;
using System.Windows.Media;
using HomeNet.Core;

namespace HomeNet.App;

public partial class MainWindow : Window
{
    readonly AppState _s;
    PeriodKind _kind = PeriodKind.Day;
    DayRange _range;
    // Device tab: _transport and _network. Home tab: _everything and _device. Either: _app.
    bool _home, _everything, _busy, _table, _allApps;
    string? _transport, _network, _device, _app, _homeNet;

    public MainWindow(AppState s)
    {
        InitializeComponent();
        _s = s;
        _range = s.Range(_kind, s.Today);
        _busy = true; KDay.IsChecked = true; TabDevice.IsChecked = true; _busy = false;
        s.Updated += Render;
        Closed += (_, _) => s.Updated -= Render;
        Render();
    }

    void OnKind(object o, RoutedEventArgs e)
    {
        if (_busy) return;
        var old = _range;
        _kind = Enum.Parse<PeriodKind>((string)((RadioButton)o).Tag);
        // Stay on the days being looked at, but never open on an empty future.
        var anchor = old.End.AddDays(-1) < _s.Today ? old.End.AddDays(-1) : _s.Today;
        _range = _kind == PeriodKind.Custom ? new(old.Start, anchor.AddDays(1)) : _s.Range(_kind, anchor);
        Render();
    }
    void OnPrev(object o, RoutedEventArgs e) => Move(-1);
    void OnNext(object o, RoutedEventArgs e) => Move(1);
    void Move(int by) { _range = Periods.Shift(_range, _kind, by, _s.WeekStart, _s.MonthStart); Render(); }
    void OnDates(object? o, SelectionChangedEventArgs e)
    {
        if (_busy || From.SelectedDate is not { } a || To.SelectedDate is not { } b) return;
        if (b < a) { if (ReferenceEquals(o, From)) b = a; else a = b; }
        _range = new(DateOnly.FromDateTime(a), DateOnly.FromDateTime(b).AddDays(1));
        Render();
    }
    void OnRefresh(object o, RoutedEventArgs e) => _s.Refresh();
    void OnTable(object o, RoutedEventArgs e) { _table = !_table; Render(); }
    void OnMore(object o, RoutedEventArgs e) { _allApps = !_allApps; Render(); }
    void OnTab(object o, RoutedEventArgs e) { if (_busy) return; _home = ReferenceEquals(o, TabHome); _app = null; Render(); }
    void OnClear(object o, RoutedEventArgs e) { if (_app != null) _app = null; else _device = _network = null; Render(); }
    void OnSettings(object o, RoutedEventArgs e) => Dialogs.Settings(this, _s);
    void OnLink(object o, RoutedEventArgs e) => Dialogs.Link(this, _s);
    void OnEdit(object o, RoutedEventArgs e)
    {
        if (_home) { if (_device != null) Dialogs.EditDevice(this, _s, _device); }
        else if (_network != null) Dialogs.EditNetwork(this, _s, _network);
    }

    void Render()
    {
        var t = _s.Text;
        _busy = true;
        Title = t["app"];
        FlowDirection = t.Rtl ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
        // On the date boxes only: under an Arabic language WPF reorders names such as "Home_5G".
        From.Language = To.Language = System.Windows.Markup.XmlLanguage.GetLanguage(t.Rtl ? "ar-EG" : "en-GB");
        KDay.Content = t["day"]; KWeek.Content = t["week"]; KMonth.Content = t["month"]; KCustom.Content = t["custom"];
        LinkBtn.Content = t["link"]; SettingsBtn.Content = t["settings"];
        foreach (var (b, k) in new[] { (RefreshBtn, "refresh"), (Prev, "prev"), (Next, "next") }) { b.ToolTip = t[k]; AutomationProperties.SetName(b, t[k]); }
        PrevG.Text = t.Rtl ? "\uE76C" : "\uE76B"; NextG.Text = t.Rtl ? "\uE76B" : "\uE76C";
        CustomBox.Visibility = Vis(_kind == PeriodKind.Custom);
        FromL.Text = t["from"]; ToL.Text = t["to"];
        From.SelectedDate = _range.Start.ToDateTime(default); To.SelectedDate = _range.End.AddDays(-1).ToDateTime(default);
        RangeText.Text = t.RangeLabel(_range, _kind, _s.Today);
        Next.IsEnabled = _range.End <= _s.Today;

        TabDevice.Content = t["tabDevice"]; TabHome.Content = t["tabHome"];
        _homeNet = Core.Report.HomeWifi(_s.Store, _s.Today, TimeZoneInfo.Local);
        var nets = _s.Store.Networks().ToDictionary(n => n.Key); var prefs = _s.Store.Prefs().ToDictionary(p => p.Key);
        string NetName(string k) => t.Name(new(k, Core.Report.NameOf(k, nets, prefs), "", default));
        var scope = _home ? new Filter(Network: _everything ? null : _homeNet) : new Filter(_s.Store.DeviceId, _transport);
        // The wider report lists what can be chosen; the narrower one is what is shown.
        var wide = _s.Report(_range, scope);
        var view = _home ? scope with { Device = _device, App = _app } : scope with { Network = _network, App = _app };
        var r = view == scope ? wide : _s.Report(_range, view);
        FillScope(t, wide, nets, NetName);

        var devices = _s.Store.Devices().ToDictionary(d => d.Id);
        var chosen = _app != null ? t.App(new(_app, _s.Store.AppNames().FirstOrDefault(a => a.App == _app)?.Name ?? _app[(_app.IndexOf(':') + 1)..], [], default))
            : _home ? (_device == null ? null : devices.GetValueOrDefault(_device)?.Name) : _network == null ? null : NetName(_network);
        FilterBox.Visibility = Vis(chosen != null);
        FilterText.Text = $"{t["showing"]} {chosen}"; FilterEdit.Content = t["edit"]; FilterClear.Content = t["showAll"];
        FilterEdit.Visibility = Vis(_app == null);

        TotalL.Text = chosen ?? (_home ? t["householdTotal"] : t[_transport ?? "deviceTotal"]);
        (Total.Text, TotalU.Text) = t.Split(r.Total.Total);
        Split.Text = $"{t["download"]} {t.Size(r.Total.Rx)}   ·   {t["upload"]} {t.Size(r.Total.Tx)}";
        Note.Text = r.Total.Total == 0 ? t["empty"] : r.HotspotSkipped.Total > 0 ? string.Format(t["hotspotSkipped"], t.Size(r.HotspotSkipped.Total)) : "";
        Note.Visibility = Vis(Note.Text != "");
        TableBtn.Content = t[_table ? "chart" : "table"];
        // An app's single day has no hours to draw.
        var drawable = r.Series.Count > 1;
        TableBtn.Visibility = Vis(drawable); Plot.Visibility = Vis(drawable && !_table); Table.Visibility = Vis(drawable && _table);
        if (_table) FillTable(r, t); else Plot.Show(r, t, _s.IsDark);

        AppsCard.Visibility = Vis(_app == null);
        Grid.SetColumn(Side, _app == null ? 2 : 0); Grid.SetColumnSpan(Side, _app == null ? 1 : 3);
        AppsL.Text = t["topApps"];
        FillApps(r.Apps, t, _home && _device == null ? devices : null);
        DevL.Text = t["devices"]; DevNote.Text = t["onlyLinked"];
        DevCard.Visibility = Vis(_home && (_device == null || _app != null)); DevNote.Visibility = Vis(_app == null);
        List(Devs, r.Devices, t, x => _device = x.Id);
        NetL.Text = t["networks"];
        NetCard.Visibility = Vis(_home ? _everything || _app != null : _network == null || _app != null);
        List(Nets, r.Networks, t, x => { if (!_home) { _transport = Transports.Contains(x.Kind) ? x.Kind : null; _network = x.Id; } });
        Footer.Text = _s.ReadError != null ? $"{t["readError"]} {_s.ReadError}" : _s.LastRead is { } at ? $"{t["updated"]} {t.Ago(at)}" + (_s.Reading ? $" · {t["readingApps"]}" : "") : t[_s.Store.FirstHour() == null ? "reading" : "refreshing"];
        RefreshBtn.IsEnabled = !_s.Reading;
        _busy = false;
    }

    static readonly string[] Transports = [Core.Kinds.Wifi, Core.Kinds.Mobile, Core.Kinds.Ethernet];

    RadioButton Chip(string text, bool on, string group, Action pick)
    {
        var b = new RadioButton { Content = text.Replace("_", "__") /* a single underscore would mark a shortcut key and disappear */, IsChecked = on, GroupName = group, Margin = new(0, 0, 6, 6), Style = (Style)FindResource(typeof(System.Windows.Controls.Primitives.ToggleButton)) };
        AutomationProperties.SetName(b, text);
        b.Checked += (_, _) => { if (!_busy) { pick(); Render(); } };
        return b;
    }

    void FillScope(Text t, Report wide, Dictionary<string, Network> nets, Func<string, string> name)
    {
        Scope.Children.Clear();
        if (_home)
        {
            Scope.Children.Add(Chip(_homeNet == null ? t["homeWifi"] : name(_homeNet), !_everything, "scope", () => { _everything = false; _device = null; }));
            Scope.Children.Add(Chip(t["everything"], _everything, "scope", () => { _everything = true; _device = null; }));
            var change = new Button { Content = t["changeHome"], Margin = new(6, 0, 0, 6), Visibility = Vis(!_everything) };
            change.Click += (_, _) => Dialogs.HomeWifi(this, _s, _homeNet);
            Scope.Children.Add(change);
            return;
        }
        Scope.Children.Add(Chip(t["all"], _transport == null, "scope", () => _transport = _network = null));
        // A PC has no SIM as a rule: offer only the kinds it has ever used.
        var mine = nets.Values.Where(n => n.Key.StartsWith("wifi:") || n.Key.Contains(_s.Store.DeviceId)).Select(n => n.Kind).ToHashSet();
        foreach (var k in Transports.Where(mine.Contains))
            Scope.Children.Add(Chip(t[k], _transport == k, "scope", () => { _transport = k; _network = null; }));
        if (_transport == null) return;
        var keys = wide.Networks.Select(n => n.Id).Union(_network == null ? [] : [_network]).ToList();
        var pick = new ComboBox { MinWidth = 220, Margin = new(12, 0, 0, 6), ItemsSource = keys.Select(name).Prepend(t["allNets"]).ToList(), SelectedIndex = _network == null ? 0 : keys.IndexOf(_network) + 1 };
        AutomationProperties.SetName(pick, t["networks"]);
        pick.SelectionChanged += (_, _) => { if (!_busy) { _network = pick.SelectedIndex <= 0 ? null : keys[pick.SelectedIndex - 1]; Render(); } };
        Scope.Children.Add(pick);
    }

    void FillApps(List<AppShare> apps, Text t, Dictionary<string, Device>? devices)
    {
        AppsBox.Children.Clear();
        var top = apps.Where(a => a.Id != "").Select(a => a.Bytes.Total).DefaultIfEmpty(1).Max(); // not the unidentified rest
        if (apps.Count == 0) AppsBox.Children.Add(new TextBlock { Text = "—", Style = (Style)FindResource("Quiet") });
        foreach (var a in _allApps ? apps : apps.Take(8))
        {
            var on = devices == null ? "" : string.Join(t.Rtl ? "، " : ", ", a.Devices.Select(d => devices.GetValueOrDefault(d)?.Name).Where(n => n != null));
            var b = Row(AppIcons.Get(_s, a.Id), t.App(a), on, a.Bytes, top, t);
            if (a.Id != "") b.Click += (_, _) => { _app = a.Id; Render(); }; else b.IsHitTestVisible = b.Focusable = false;
            AppsBox.Children.Add(b);
        }
        MoreApps.Visibility = Vis(apps.Count > 8);
        MoreApps.Content = _allApps ? t["lessApps"] : string.Format(t["allApps"], apps.Count);
    }

    static Visibility Vis(bool b) => b ? Visibility.Visible : Visibility.Collapsed;

    void FillTable(Report r, Text t)
    {
        var g = new GridView();
        foreach (var (h, p, w) in new[] { ("", "A", 200.0), (t["download"], "B", 130), (t["upload"], "C", 130), (t["total"], "D", 130) })
            g.Columns.Add(new() { Header = h, Width = w, DisplayMemberBinding = new Binding(p) });
        Table.View = g;
        Table.ItemsSource = r.Series.Where(p => p.Bytes.Total > 0).Reverse()
            .Select(p => new { A = Chart.Label(p.Start, r.Step, t, true), B = t.Size(p.Bytes.Rx), C = t.Size(p.Bytes.Tx), D = t.Size(p.Bytes.Total) }).ToList();
    }

    void List(StackPanel into, List<Share> items, Text t, Action<Share> pick)
    {
        into.Children.Clear();
        if (items.Count == 0) into.Children.Add(new TextBlock { Text = "—", Style = (Style)FindResource("Quiet") });
        foreach (var x in items)
        {
            var icon = new TextBlock { Style = (Style)FindResource("Glyph"), Text = KindIcon(x.Kind) };
            var b = Row(icon, t.Name(x), "", x.Bytes, items[0].Bytes.Total, t);
            b.Click += (_, _) => { pick(x); Render(); };
            into.Children.Add(b);
        }
    }

    Button Row(FrameworkElement icon, string name, string sub, Bytes bytes, long max, Text t)
    {
        Brush bar = Hex(_s.IsDark ? "#338ced" : "#257de0"), track = Hex(_s.IsDark ? "#1FFFFFFF" : "#14000000");
        var line = new DockPanel();
        var value = new TextBlock { Text = t.Size(bytes.Total), FontWeight = FontWeights.SemiBold, Margin = new(10, 0, 0, 0) };
        DockPanel.SetDock(value, Dock.Right);
        line.Children.Add(value);
        line.Children.Add(new TextBlock { Text = name, TextTrimming = TextTrimming.CharacterEllipsis });
        var body = new StackPanel { Children = { line } };
        if (sub != "") body.Children.Add(new TextBlock { Text = sub, Style = (Style)FindResource("Quiet"), FontSize = 11, TextTrimming = TextTrimming.CharacterEllipsis });
        body.Children.Add(Bar(bytes.Total, max, bar, track, 5));
        icon.Margin = new(0, 0, 12, 0); icon.VerticalAlignment = VerticalAlignment.Center;
        DockPanel.SetDock(icon, Dock.Left);
        var b = new Button
        {
            HorizontalContentAlignment = HorizontalAlignment.Stretch, HorizontalAlignment = HorizontalAlignment.Stretch,
            Background = Brushes.Transparent, BorderThickness = new(0), Padding = new(6, 6, 6, 6), Margin = new(-6, 0, -6, 0),
            ToolTip = $"{name}\n{t["download"]} {t.Size(bytes.Rx)} · {t["upload"]} {t.Size(bytes.Tx)}",
            Content = new DockPanel { Children = { icon, body } }
        };
        AutomationProperties.SetName(b, $"{name} {t.Size(bytes.Total)}");
        return b;
    }

    static Brush Hex(string s) => new SolidColorBrush((Color)ColorConverter.ConvertFromString(s));
    public static string KindIcon(string kind) => kind switch
    {
        Core.Kinds.Wifi => "\uE701", Core.Kinds.Mobile => "\uEC3B", Core.Kinds.Ethernet => "\uE839", "windows" => "\uE7F8", "android" => "\uE8EA", _ => "\uE774"
    };

    public static UIElement Bar(long value, long max, Brush fill, Brush track, double h)
    {
        var share = max <= 0 ? 0 : Math.Min(1, (double)value / max);
        var g = new Grid { Height = h, Margin = new(0, 6, 0, 0) };
        g.ColumnDefinitions.Add(new() { Width = new(share, GridUnitType.Star), MinWidth = value > 0 ? h : 0 });
        g.ColumnDefinitions.Add(new() { Width = new(1 - share, GridUnitType.Star) });
        var t = new Border { Background = track, CornerRadius = new(h / 2) };
        Grid.SetColumnSpan(t, 2);
        g.Children.Add(t);
        g.Children.Add(new Border { Background = fill, CornerRadius = new(h / 2) });
        return g;
    }
}
