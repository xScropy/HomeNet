using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using Windows.Networking.Connectivity;

namespace HomeNet.Core;

/// <summary>Reads the usage Windows records per app and network. One query a day per network, about a second each.</summary>
public static class AppReader
{
    const long Small = 10 * 1024;

    /// <summary>Reads today and yesterday, and any earlier day not read yet, newest first. Saves after each day.</summary>
    public static async Task RefreshAsync(Store store, TimeZoneInfo tz, CancellationToken ct = default)
    {
        var now = DateTimeOffset.UtcNow;
        var today = Days.Of(Periods.Today(tz, now));
        var oldest = Days.Of(Periods.Today(tz, now - UsageReader.History)) + 1;
        // Every day up to appsDone is read; a first run that was interrupted has not set it and starts again.
        var done = store.GetMeta("appsDone") is { } d ? long.Parse(d) : oldest - 1;
        var profiles = NetworkInformation.GetConnectionProfiles().Select(p => (Profile: p, UsageReader.Identify(p, store.DeviceId, now.ToUnixTimeMilliseconds()).Key)).ToLookup(x => x.Key, x => x.Profile);
        for (var day = today; day >= Math.Max(oldest, Math.Min(done, today - 1)); day--)
        {
            ct.ThrowIfCancellationRequested();
            var (from, to) = (Periods.StartHour(Days.Date(day), tz), Periods.StartHour(Days.Date(day + 1), tz));
            var end = Hours.Time(to) < now ? Hours.Time(to) : now;
            // Only networks with usage that day: the rest would be a second each for nothing.
            var used = store.Usage(from, to).Where(u => u.Device == store.DeviceId && u.Rx + u.Tx >= Small).Select(u => u.Network).Distinct();
            var sums = new Dictionary<(string Net, string App), Bytes>();
            var names = new Dictionary<string, string>();
            foreach (var net in used)
                foreach (var p in profiles[net])
                    foreach (var u in await p.GetAttributedNetworkUsageAsync(Hours.Time(from), end, new NetworkUsageStates()).AsTask(ct))
                    {
                        var (app, name) = Identify(u.AttributionId, u.AttributionName);
                        names[app] = name;
                        sums[(net, app)] = sums.GetValueOrDefault((net, app)) + new Bytes((long)u.BytesReceived, (long)u.BytesSent);
                    }
            var rows = sums.Where(s => s.Key.App != "" && s.Value.Total >= Small).Select(s => new AppRow("", s.Key.Net, s.Key.App, day, s.Value.Rx, s.Value.Tx)).ToList();
            // Kept on this PC only, for icons after a restart.
            foreach (var a in rows.Select(r => r.App).Distinct())
                if (PathOf(a) is { } path && store.GetMeta("path:" + a) != path) store.SetMeta("path:" + a, path);
            store.SaveOwnApps(rows.Select(r => r.App).Distinct().Select(a => new AppName(a, names[a], 0)), rows);
        }
        store.SetMeta("appsDone", today.ToString());
    }

    static readonly Dictionary<string, (string, string)> Known = [];
    static Dictionary<string, string>? _drives;

    /// <summary>Path of an app on this PC, for its icon.</summary>
    public static string? PathOf(string app) { lock (Known) return Paths.GetValueOrDefault(app); }
    static readonly Dictionary<string, string> Paths = [];

    /// <summary>
    /// The same program keeps one identity when an update moves it to another folder, so the file name is used, not the
    /// path. An empty id is traffic Windows itself could not attribute; it stays in the "unidentified" remainder.
    /// </summary>
    public static (string App, string Name) Identify(string id, string? given)
    {
        if (string.IsNullOrWhiteSpace(id)) return ("", "");
        lock (Known)
        {
            if (Known.TryGetValue(id, out var k)) return k;
            var r = Resolve(id, given);
            Known[id] = r;
            return r;
        }
    }

    static (string, string) Resolve(string id, string? given)
    {
        if (id.Contains('\\'))
        {
            var path = ToDrivePath(id);
            var file = Path.GetFileName(id);
            if (file.Equals("svchost.exe", StringComparison.OrdinalIgnoreCase)) return ("win:system", "");
            var app = "win:" + file.ToLowerInvariant();
            string? label = null;
            try
            {
                var v = FileVersionInfo.GetVersionInfo(path);
                label = new[] { v.FileDescription, v.ProductName }.FirstOrDefault(s => !string.IsNullOrWhiteSpace(s))?.Trim();
                // Installers and helpers often say only "Setup" or repeat the file name.
                if (label != null && label.Length > 48) label = null;
                Paths[app] = path;
            }
            catch (Exception) { /* removed since, or not readable */ }
            return (app, label ?? (string.IsNullOrWhiteSpace(given) ? Path.GetFileNameWithoutExtension(file) : given));
        }
        if (id.Equals("System", StringComparison.OrdinalIgnoreCase)) return ("win:system", "");
        // Store apps: Family_hash or Family_hash!App.
        var family = id.Split('!')[0];
        var name = given;
        if (string.IsNullOrWhiteSpace(name))
            try
            {
                var p = new Windows.Management.Deployment.PackageManager().FindPackagesForUser("", family).FirstOrDefault();
                name = p?.DisplayName;
                if (p != null) lock (Paths) { if (p.Logo?.LocalPath is { Length: > 0 } logo) Paths["win:" + family.ToLowerInvariant()] = logo; }
            }
            catch (Exception) { /* name below */ }
        return ("win:" + family.ToLowerInvariant(), string.IsNullOrWhiteSpace(name) ? family.Split('_')[0] : name);
    }

    /// <summary>\device\harddiskvolume4\x -> C:\x</summary>
    static string ToDrivePath(string p)
    {
        if (_drives == null)
        {
            _drives = [];
            var buf = new char[1024];
            foreach (var d in DriveInfo.GetDrives())
            {
                var letter = d.Name.TrimEnd('\\');
                var n = QueryDosDevice(letter, buf, buf.Length);
                if (n > 0) _drives[new string(buf, 0, Array.IndexOf(buf, '\0'))] = letter;
            }
        }
        foreach (var (device, letter) in _drives)
            if (p.StartsWith(device + "\\", StringComparison.OrdinalIgnoreCase)) return letter + p[device.Length..];
        return p;
    }
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern int QueryDosDevice(string name, [Out] char[] target, int max);
}
