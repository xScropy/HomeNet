using HomeNet.Core;
using Windows.Networking.Connectivity;

namespace HomeNet.Tests;

/// <summary>Reads this PC's real record. Passes trivially where there is none.</summary>
public class LiveTests(Xunit.Abstractions.ITestOutputHelper log)
{
    [Fact]
    public async Task HourlyReadingAddsUpToTheSystemTotal()
    {
        var now = DateTimeOffset.UtcNow;
        var from = UsageReader.ClampStart(null, now);
        var sw = System.Diagnostics.Stopwatch.StartNew();
        var (_, rows) = await UsageReader.ReadAsync("me", from, now);
        log.WriteLine($"full read {sw.ElapsedMilliseconds} ms, {rows.Count} rows");
        double system = 0;
        var totals = await Task.WhenAll(NetworkInformation.GetConnectionProfiles().Select(p =>
            p.GetNetworkUsageAsync(Hours.Time(from), now, DataUsageGranularity.Total, new NetworkUsageStates()).AsTask()));
        foreach (var u in totals.SelectMany(x => x)) system += u.BytesReceived + u.BytesSent;
        double ours = rows.Sum(r => (double)(r.Rx + r.Tx));
        log.WriteLine($"ours {ours / (1L << 30):F3} GB, system {system / (1L << 30):F3} GB");
        Assert.InRange(ours, system * .995 - 1e6, system * 1.005 + 5e7); // traffic goes on while we read
    }

    [Fact]
    public async Task AppsOfADayAddUpToTheSystemsOwnList()
    {
        using var t = new TempStore("live");
        var tz = TimeZoneInfo.Local; var now = DateTimeOffset.UtcNow; var today = Periods.Today(tz, now);
        var from = Periods.StartHour(today.AddDays(-1), tz);
        var (nets, rows) = await UsageReader.ReadAsync("", from, now, p => p.GetNetworkConnectivityLevel() != NetworkConnectivityLevel.None);
        t.S.SaveOwn(nets, rows);
        t.S.SetMeta("appsDone", (Days.Of(today) - 1).ToString()); // two days are enough here
        var sw = System.Diagnostics.Stopwatch.StartNew();
        await AppReader.RefreshAsync(t.S, tz);
        var r = Report.Build(t.S, new(today.AddDays(-1), today.AddDays(1)), tz);
        double apps = r.Apps.Where(a => a.Id != "").Sum(a => (double)a.Bytes.Total);
        log.WriteLine($"{sw.ElapsedMilliseconds} ms; {r.Apps.Count} apps, {apps / (1L << 30):F2} of {r.Total.Total / (double)(1L << 30):F2} GB named");
        foreach (var a in r.Apps.Take(8)) log.WriteLine($"{a.Bytes.Total / (double)(1L << 30):F2} GB [{a.Id}] {a.Name} path={(AppReader.PathOf(a.Id) != null)}");
        Assert.True(apps <= r.Total.Total * 1.02 + 5e7);
    }
}
