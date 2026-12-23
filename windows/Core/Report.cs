namespace HomeNet.Core;

public sealed record Share(string Id, string Name, string Kind, Bytes Bytes);
/// <summary>Devices are those it was used on, most first. An empty Id is what the systems did not attribute to an app.</summary>
public sealed record AppShare(string Id, string Name, List<string> Devices, Bytes Bytes);
public sealed record Point(DateTime Start, Bytes Bytes);
public enum Step { Hour, Day, Month }
/// <summary>With no Device, the household: hotspot traffic counts once. Kind is wifi or mobile. Network is a key after merges.</summary>
public sealed record Filter(string? Device = null, string? Kind = null, string? Network = null, string? App = null);

public sealed record Report(Bytes Total, List<Share> Devices, List<Share> Networks, List<AppShare> Apps, List<Point> Series, Step Step, Bytes HotspotSkipped)
{
    public static Report Build(Store store, DayRange range, TimeZoneInfo tz, Filter? filter = null)
    {
        var f = filter ?? new();
        var devices = store.Devices().ToDictionary(d => d.Id);
        var networks = store.Networks().ToDictionary(n => n.Key);
        var prefs = store.Prefs().ToDictionary(p => p.Key);

        string Resolve(string key)
        {
            // Bounded, so two networks merged into each other cannot loop.
            for (var i = 0; i < 8 && prefs.TryGetValue(key, out var p) && !string.IsNullOrEmpty(p.Into); i++) key = p.Into!;
            return key;
        }
        // The network to count under, null to leave out, or "" when a hotspot's phone already counted it.
        string? Place(string device, string net)
        {
            if (!devices.TryGetValue(device, out var d) || (f.Device != null ? device != f.Device : d.Hidden)) return null;
            var kind = networks.GetValueOrDefault(net)?.Kind;
            if (kind == Kinds.Virtual || (f.Kind != null && kind != f.Kind)) return null;
            var key = Resolve(net);
            if (f.Network != null && key != f.Network) return null;
            var owner = f.Device != null ? null : new[] { net, key }.Select(k => prefs.GetValueOrDefault(k)?.Hotspot).FirstOrDefault(h => !string.IsNullOrEmpty(h));
            return owner != null && owner != device && devices.TryGetValue(owner, out var o) && !o.Hidden ? "" : key;
        }

        Bytes total = default, skipped = default;
        var byDevice = new Dictionary<string, Bytes>();
        var byNetwork = new Dictionary<string, Bytes>();
        var byHour = new Dictionary<long, Bytes>();
        var byDay = new Dictionary<DateOnly, Bytes>();
        static void Add<T>(Dictionary<T, Bytes> d, T k, Bytes b) where T : notnull => d[k] = d.GetValueOrDefault(k) + b;
        void Count(string device, string key, Bytes b) { total += b; Add(byDevice, device, b); Add(byNetwork, key, b); }

        var byApp = new Dictionary<string, Dictionary<string, Bytes>>();
        foreach (var a in store.Apps(Days.Of(range.Start), Days.Of(range.End)))
        {
            if (f.App != null && a.App != f.App) continue;
            var b = new Bytes(a.Rx, a.Tx);
            if (b.Total == 0 || Place(a.Device, a.Network) is not { Length: > 0 } key) continue;
            if (!byApp.TryGetValue(a.App, out var on)) byApp[a.App] = on = [];
            Add(on, a.Device, b);
            if (f.App != null) { Count(a.Device, key, b); Add(byDay, Days.Date(a.Day), b); }
        }
        var (from, to) = Periods.HourRange(range, tz);
        if (f.App == null)
            foreach (var u in store.Usage(from, to))
            {
                var b = new Bytes(u.Rx, u.Tx);
                if (b.Total == 0 || Place(u.Device, u.Network) is not { } key) continue;
                if (key == "") { skipped += b; continue; }
                Count(u.Device, key, b); Add(byHour, u.Hour, b);
            }

        var names = store.AppNames().ToDictionary(a => a.App, a => a.Name);
        var apps = byApp.Select(x => new AppShare(x.Key, names.GetValueOrDefault(x.Key) ?? x.Key[(x.Key.IndexOf(':') + 1)..],
            [.. x.Value.OrderByDescending(d => d.Value.Total).Select(d => d.Key)], x.Value.Values.Aggregate(default(Bytes), (s, b) => s + b))).OrderByDescending(a => a.Bytes.Total).ToList();
        // Shown, so the list adds up to the total instead of quietly missing some.
        var rest = total - apps.Aggregate(default(Bytes), (s, a) => s + a.Bytes);
        if (f.App == null && rest.Total > Math.Max(1L << 20, total.Total / 200)) apps.Add(new("", "", [], rest));

        var step = range.Days <= 1 && f.App == null ? Step.Hour : range.Days <= 93 ? Step.Day : Step.Month;
        DateTime Local(long h) => TimeZoneInfo.ConvertTime(Hours.Time(h), tz).DateTime;
        List<Point> series;
        if (step == Step.Hour) series = [.. Enumerable.Range(0, (int)(to - from)).Select(i => new Point(Local(from + i), byHour.GetValueOrDefault(from + i)))];
        else
        {
            foreach (var (h, b) in byHour) Add(byDay, DateOnly.FromDateTime(Local(h)), b);
            var sums = new SortedDictionary<DateTime, Bytes>();
            for (var d = range.Start; d < range.End; d = d.AddDays(1))
            {
                var k = step == Step.Day ? d.ToDateTime(default) : new DateTime(d.Year, d.Month, 1);
                sums[k] = sums.GetValueOrDefault(k) + byDay.GetValueOrDefault(d);
            }
            series = [.. sums.Select(x => new Point(x.Key, x.Value))];
        }
        return new(total,
            [.. byDevice.Select(x => new Share(x.Key, devices[x.Key].Name, devices[x.Key].Kind, x.Value)).OrderByDescending(x => x.Bytes.Total)],
            [.. byNetwork.Select(x => new Share(x.Key, NameOf(x.Key, networks, prefs), networks.GetValueOrDefault(x.Key)?.Kind ?? Kinds.Other, x.Value)).OrderByDescending(x => x.Bytes.Total)],
            apps, series, step, skipped);
    }

    /// <summary>Empty when the system never said which network it was; the UI names it.</summary>
    public static string NameOf(string key, Dictionary<string, Network> networks, Dictionary<string, Pref> prefs) =>
        prefs.GetValueOrDefault(key)?.Name is { Length: > 0 } custom ? custom : networks.GetValueOrDefault(key)?.Name ?? "";

    /// <summary>The Wi-Fi the owner chose, or the one most devices use, then the busiest.</summary>
    public static string? HomeWifi(Store store, DateOnly today, TimeZoneInfo tz)
    {
        if (store.Prefs().FirstOrDefault(p => p.Key == "home")?.Into is { Length: > 0 } chosen) return chosen;
        var r = new DayRange(today.AddDays(-59), today.AddDays(1));
        var all = Build(store, r, tz, new(Kind: Kinds.Wifi));
        var used = all.Devices.SelectMany(d => Build(store, r, tz, new(d.Id, Kinds.Wifi)).Networks.Select(n => n.Id)).GroupBy(x => x).ToDictionary(g => g.Key, g => g.Count());
        return all.Networks.Where(n => n.Id.StartsWith("wifi:")).OrderByDescending(n => used.GetValueOrDefault(n.Id)).ThenByDescending(n => n.Bytes.Total).FirstOrDefault()?.Id;
    }
}
