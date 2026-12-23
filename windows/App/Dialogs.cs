using System.Windows;
using System.Windows.Controls;
using HomeNet.Core;

namespace HomeNet.App;

public static partial class Dialogs
{
    sealed record Opt(string Value, string Label) { public override string ToString() => Label; }

    static (Window W, StackPanel Body) Make(Window owner, Text t, string title, double width = 460)
    {
        var body = new StackPanel { Margin = new(24, 16, 24, 24) };
        var w = new Window
        {
            Owner = owner, Title = title, Width = width, SizeToContent = SizeToContent.Height, MaxHeight = 760, ResizeMode = ResizeMode.NoResize,
            WindowStartupLocation = WindowStartupLocation.CenterOwner, ShowInTaskbar = false,
            FlowDirection = t.Rtl ? FlowDirection.RightToLeft : FlowDirection.LeftToRight,
            Content = new ScrollViewer { Content = body, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }
        };
        w.PreviewKeyDown += (_, e) => { if (e.Key == System.Windows.Input.Key.Escape) w.Close(); };
        return (w, body);
    }

    static TextBlock Label(string s) => new() { Text = s, Margin = new(0, 12, 0, 4) };
    static TextBlock Quiet(string s) => new() { Text = s, TextWrapping = TextWrapping.Wrap, Style = (Style)Application.Current.FindResource("Quiet"), Margin = new(0, 4, 0, 0) };

    static ComboBox Pick(Panel p, string label, IEnumerable<Opt> options, string value)
    {
        var c = new ComboBox { ItemsSource = options.ToList(), HorizontalAlignment = HorizontalAlignment.Stretch };
        c.SelectedItem = ((List<Opt>)c.ItemsSource).FirstOrDefault(o => o.Value == value) ?? ((List<Opt>)c.ItemsSource)[0];
        System.Windows.Automation.AutomationProperties.SetName(c, label);
        p.Children.Add(Label(label)); p.Children.Add(c);
        return c;
    }
    static string Val(ComboBox c) => ((Opt)c.SelectedItem).Value;
    static TextBox Input(Panel p, string label, string value)
    {
        var b = new TextBox { Text = value, MaxLength = 60 };
        System.Windows.Automation.AutomationProperties.SetName(b, label);
        p.Children.Add(Label(label)); p.Children.Add(b);
        return b;
    }

    static void Buttons(Window w, Panel p, Text t, Action save)
    {
        var ok = new Button { Content = t["save"], IsDefault = true, MinWidth = 90, Style = (Style)Application.Current.FindResource("AccentButtonStyle") };
        ok.Click += (_, _) => { save(); w.Close(); };
        var no = new Button { Content = t["cancel"], MinWidth = 90, Margin = new(8, 0, 0, 0) };
        no.Click += (_, _) => w.Close();
        p.Children.Add(new StackPanel { Orientation = Orientation.Horizontal, Margin = new(0, 22, 0, 0), Children = { ok, no } });
    }

    public static void EditDevice(Window owner, AppState s, string id)
    {
        var t = s.Text; var d = s.Store.Devices().First(x => x.Id == id);
        var (w, p) = Make(owner, t, t["edit"]);
        var name = Input(p, t["name"], d.Name);
        var hide = new CheckBox { Content = t["hideDevice"], IsChecked = d.Hidden, Margin = new(0, 14, 0, 0), Visibility = id == s.Store.DeviceId ? Visibility.Collapsed : Visibility.Visible };
        p.Children.Add(hide);
        Buttons(w, p, t, () =>
        {
            if (name.Text.Trim() is { Length: > 0 } n && n != d.Name) s.Store.RenameDevice(id, n);
            if (hide.IsChecked == true != d.Hidden) s.Store.HideDevice(id, hide.IsChecked == true);
        });
        w.ShowDialog();
    }

    public static void HomeWifi(Window owner, AppState s, string? current)
    {
        var t = s.Text; var (w, p) = Make(owner, t, t["homeWifi"]);
        var nets = s.Store.Networks().ToDictionary(n => n.Key); var prefs = s.Store.Prefs().ToDictionary(x => x.Key);
        var options = nets.Keys.Where(k => k.StartsWith("wifi:") && string.IsNullOrEmpty(prefs.GetValueOrDefault(k)?.Into)).Select(k => new Opt(k, Report.NameOf(k, nets, prefs))).OrderBy(o => o.Label).ToList();
        if (options.Count == 0) { p.Children.Add(Quiet(t["noHome"])); w.ShowDialog(); return; }
        var pick = Pick(p, t["homeWifi"], options, current ?? "");
        Buttons(w, p, t, () => s.Store.SetPref("home", null, Val(pick), null));
        w.ShowDialog();
    }

    public static void EditNetwork(Window owner, AppState s, string key)
    {
        var t = s.Text;
        var nets = s.Store.Networks().ToDictionary(n => n.Key); var prefs = s.Store.Prefs().ToDictionary(x => x.Key);
        var old = prefs.GetValueOrDefault(key);
        var (w, p) = Make(owner, t, t["edit"]);
        var name = Input(p, t["name"], Report.NameOf(key, nets, prefs));
        var others = nets.Values.Where(n => n.Key != key && n.Kind != Kinds.Virtual && prefs.GetValueOrDefault(n.Key)?.Into is null or "")
            .Select(n => new Opt(n.Key, t.Name(new(n.Key, Report.NameOf(n.Key, nets, prefs), n.Kind, default)))).OrderBy(o => o.Label);
        var into = Pick(p, t["mergeInto"], others.Prepend(new("", t["noMerge"])), old?.Into ?? "");
        ComboBox? hot = null;
        if (nets.GetValueOrDefault(key)?.Kind == Kinds.Wifi)
        {
            hot = Pick(p, t["hotspotOf"], s.Store.Devices().Where(d => d.Id != s.Store.DeviceId || d.Kind == "android").Select(d => new Opt(d.Id, d.Name)).Prepend(new("", t["noHotspot"])), old?.Hotspot ?? "");
            p.Children.Add(Quiet(t["hotspotHelp"]));
        }
        Buttons(w, p, t, () =>
        {
            var n = name.Text.Trim();
            s.Store.SetPref(key, n == nets.GetValueOrDefault(key)?.Name ? null : n, Null(Val(into)), hot == null ? old?.Hotspot : Null(Val(hot)));
        });
        w.ShowDialog();
    }
    static string? Null(string v) => v == "" ? null : v;

    public static void Settings(Window owner, AppState s)
    {
        var t = s.Text;
        var (w, p) = Make(owner, t, t["settings"]);
        var me = s.Store.Devices().First(d => d.Id == s.Store.DeviceId);
        var name = Input(p, t["thisPc"], me.Name);
        var month = Pick(p, t["monthStart"], Enumerable.Range(1, 31).Select(i => new Opt(i.ToString(), i.ToString())), s.MonthStart.ToString());
        var week = Pick(p, t["weekStart"], new[] { 6, 0, 1 }.Select(i => new Opt(i.ToString(), t.Culture.DateTimeFormat.GetDayName((DayOfWeek)i))), ((int)s.WeekStart).ToString());
        var units = Pick(p, t["units"], [new("binary", t["binary"]), new("decimal", t["decimal"])], s.DecimalUnits ? "decimal" : "binary");
        var lang = Pick(p, t["language"], [new("ar", "العربية"), new("en", "English")], s.Lang);
        var theme = Pick(p, t["theme"], [new("system", t["system"]), new("light", t["light"]), new("dark", t["dark"])], s.Theme);
        var auto = new CheckBox { Content = t["autostart"], IsChecked = s.AutoStart, Margin = new(0, 16, 0, 0) };
        var widget = new CheckBox { Content = t["widget"], IsChecked = s.Widget, Margin = new(0, 6, 0, 0) };
        var share = new CheckBox { Content = t["shareApps"], IsChecked = s.ShareApps, Margin = new(0, 6, 0, 0) };
        p.Children.Add(auto); p.Children.Add(widget); p.Children.Add(share); p.Children.Add(Quiet(t["shareAppsHelp"]));
        var hidden = s.Store.Devices().Where(d => d.Hidden).ToList();
        if (hidden.Count > 0) p.Children.Add(Label(t["hiddenDevices"]));
        foreach (var d in hidden)
        {
            var b = new Button { Content = $"{t["show"]} {d.Name}", Margin = new(0, 0, 0, 6) };
            b.Click += (_, _) => { s.Store.HideDevice(d.Id, false); b.IsEnabled = false; };
            p.Children.Add(b);
        }
        Buttons(w, p, t, () =>
        {
            if (name.Text.Trim() is { Length: > 0 } n && n != me.Name) s.Store.RenameDevice(me.Id, n);
            s.Set("monthStart", Val(month)); s.Set("weekStart", Val(week)); s.Set("units", Val(units)); s.Set("lang", Val(lang));
            s.Set("theme", Val(theme)); s.Set("widget", widget.IsChecked == true ? "1" : "0"); s.Set("shareApps", share.IsChecked == true ? "1" : "0");
            if (s.AutoStart != (auto.IsChecked == true)) s.AutoStart = auto.IsChecked == true;
            s.ApplyTheme();
        });
        w.ShowDialog();
    }

    public static void Link(Window owner, AppState s)
    {
        var t = s.Text;
        var (w, p) = Make(owner, t, t["link"], 480);
        void Fill()
        {
            p.Children.Clear();
            if (s.SyncError != null) p.Children.Add(Quiet(s.SyncError));
            p.Children.Add(new TextBlock { Text = t["linkHelp"], TextWrapping = TextWrapping.Wrap });
            using var data = QRCoder.QRCodeGenerator.GenerateQrCode(s.Sync.Household.PairingText(s.Sync.Hosts()), QRCoder.QRCodeGenerator.ECCLevel.M);
            var img = new System.Windows.Media.Imaging.BitmapImage();
            img.BeginInit(); img.StreamSource = new System.IO.MemoryStream(new QRCoder.PngByteQRCode(data).GetGraphic(8)); img.CacheOption = System.Windows.Media.Imaging.BitmapCacheOption.OnLoad; img.EndInit();
            var qr = new Image { Source = img, Width = 216, Height = 216, FlowDirection = FlowDirection.LeftToRight };
            System.Windows.Media.RenderOptions.SetBitmapScalingMode(qr, System.Windows.Media.BitmapScalingMode.NearestNeighbor);
            System.Windows.Automation.AutomationProperties.SetName(qr, "QR");
            p.Children.Add(new Border { Child = qr, Background = System.Windows.Media.Brushes.White, CornerRadius = new(8), HorizontalAlignment = HorizontalAlignment.Center, Margin = new(0, 14, 0, 10) });
            p.Children.Add(Quiet(t["codeHelp"]));
            var code = new TextBox { Text = s.Sync.Household.Code, IsReadOnly = true, FlowDirection = FlowDirection.LeftToRight, FontFamily = new("Consolas"), FontSize = 13 };
            var copy = new Button { Content = t["copy"], Margin = new(8, 0, 0, 0) };
            copy.Click += (_, _) => { try { Clipboard.SetText(code.Text); copy.Content = t["copied"]; } catch (System.Runtime.InteropServices.ExternalException) { } };
            p.Children.Add(Row(code, copy));
            p.Children.Add(Quiet(t["codePrivate"]));

            p.Children.Add(Label(t["haveCode"]));
            var input = new TextBox { FlowDirection = FlowDirection.LeftToRight, FontFamily = new("Consolas"), FontSize = 13 };
            System.Windows.Automation.AutomationProperties.SetName(input, t["haveCode"]);
            var join = new Button { Content = t["join"], Margin = new(8, 0, 0, 0) };
            var msg = Quiet("");
            join.Click += async (_, _) =>
            {
                if (Household.Parse(input.Text) is not { } c) { msg.Text = t["badCode"]; return; }
                join.IsEnabled = false;
                await s.Sync.Join(c);
                Fill();
                p.Children.Insert(0, new TextBlock { Text = t["joined"], TextWrapping = TextWrapping.Wrap, FontWeight = FontWeights.SemiBold, Margin = new(0, 0, 0, 12) });
            };
            p.Children.Add(Row(input, join)); p.Children.Add(msg);

            p.Children.Add(Label(t["linked"]));
            var peers = s.Store.Peers().ToDictionary(x => x.Id);
            var others = s.Store.Devices().Where(d => d.Id != s.Store.DeviceId).ToList();
            if (others.Count == 0) p.Children.Add(Quiet(t["noneLinked"]));
            foreach (var d in others)
                p.Children.Add(Quiet($"{d.Name}  ·  {(peers.TryGetValue(d.Id, out var x) ? $"{t["updated"]} {t.Ago(x.Last)}" : t["never"])}"));
            if (others.Count > 0)
            {
                var leave = new Button { Content = t["leave"], Margin = new(0, 14, 0, 0) };
                leave.Click += async (_, _) =>
                {
                    if (MessageBox.Show(w, t["leaveConfirm"], t["leave"], MessageBoxButton.OKCancel, MessageBoxImage.Warning, MessageBoxResult.Cancel,
                        t.Rtl ? MessageBoxOptions.RtlReading | MessageBoxOptions.RightAlign : 0) != MessageBoxResult.OK) return;
                    await s.Sync.Leave(); Fill();
                };
                p.Children.Add(leave);
            }
        }
        Fill();
        w.ShowDialog();
    }

    static DockPanel Row(UIElement fill, UIElement end)
    {
        var d = new DockPanel { Margin = new(0, 4, 0, 0) };
        DockPanel.SetDock(end, Dock.Right);
        d.Children.Add(end); d.Children.Add(fill);
        return d;
    }
}
