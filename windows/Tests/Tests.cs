using System.IO.Pipelines;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using HomeNet.Core;

namespace HomeNet.Tests;

public sealed class TempStore : IDisposable
{
    readonly string _dir = Directory.CreateTempSubdirectory("homenet").FullName;
    public Store S { get; }
    public TempStore(string name) => S = new(Path.Combine(_dir, "t.db"), name);
    public void Dispose() { S.Dispose(); Directory.Delete(_dir, true); }
}

public class PeriodTests
{
    public static IEnumerable<object[]> Cases() =>
        JsonDocument.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "vectors", "periods.json"))).RootElement
            .GetProperty("cases").EnumerateArray().Select(e => new object[] { e.GetRawText() });

    [Theory, MemberData(nameof(Cases))]
    public void SharedVectors(string json)
    {
        var e = JsonDocument.Parse(json).RootElement;
        int Int(string k, int d) => e.TryGetProperty(k, out var v) ? v.GetInt32() : d;
        DateOnly Day(string k) => DateOnly.Parse(e.GetProperty(k).GetString()!);
        var r = Periods.For(Enum.Parse<PeriodKind>(e.GetProperty("kind").GetString()!, true), Day("day"), (DayOfWeek)Int("weekStart", 6), Int("monthStart", 1));
        Assert.Equal(new DayRange(Day("start"), Day("end")), r);
        var (a, b) = Periods.HourRange(r, TimeZoneInfo.FindSystemTimeZoneById(e.GetProperty("tz").GetString()!));
        Assert.Equal(e.GetProperty("hours").GetInt32(), b - a);
    }

    [Fact]
    public void ShiftKeepsMonthsAdjacent()
    {
        var r = Periods.For(PeriodKind.Month, new(2026, 12, 31), DayOfWeek.Saturday, 31);
        for (var i = 0; i < 24; i++)
        {
            var p = Periods.Shift(r, PeriodKind.Month, -1, DayOfWeek.Saturday, 31);
            Assert.Equal(r.Start, p.End);
            Assert.Equal(r, Periods.Shift(p, PeriodKind.Month, 1, DayOfWeek.Saturday, 31));
            r = p;
        }
    }

    [Fact]
    public void NeverAsksWindowsForMoreThanSixtyDays()
    {
        var now = new DateTimeOffset(2026, 12, 23, 10, 30, 0, TimeSpan.Zero);
        foreach (var last in new long?[] { null, 0, Hours.Floor(now) - 24 * 200 })
            Assert.True(now - Hours.Time(UsageReader.ClampStart(last, now)) < TimeSpan.FromDays(60));
        Assert.Equal(Hours.Floor(now) - 48, UsageReader.ClampStart(Hours.Floor(now), now));
    }
}

public class StoreTests
{
    static readonly DayRange Day = new(new(2026, 12, 23), new(2026, 12, 24));
    static readonly long H = Periods.StartHour(Day.Start, TimeZoneInfo.Utc);
    static Network Wifi(string n) => new("wifi:" + n, Kinds.Wifi, n, 1);

    [Fact]
    public void RereadingDoesNotDoubleOrShrink()
    {
        using var t = new TempStore("pc");
        t.S.SaveOwn([Wifi("Home")], [new("", "wifi:Home", H, 100, 10)]);
        Assert.Equal(0, t.S.SaveOwn([Wifi("Home")], [new("", "wifi:Home", H, 100, 10)]));
        t.S.SaveOwn([], [new("", "wifi:Home", H, 40, 4)]);
        Assert.Equal(new Bytes(100, 10), Report.Build(t.S, Day, TimeZoneInfo.Utc).Total);
        t.S.SaveOwn([], [new("", "wifi:Home", H, 150, 10)]);
        Assert.Equal(new Bytes(150, 10), Report.Build(t.S, Day, TimeZoneInfo.Utc).Total);
    }

    [Fact]
    public void VpnIsLeftOutAndMergedNetworksAddUp()
    {
        using var t = new TempStore("pc");
        t.S.SaveOwn([Wifi("Home"), Wifi("Home_5G"), new("virtual:x:VPN", Kinds.Virtual, "VPN", 1)],
            [new("", "wifi:Home", H, 100, 0), new("", "wifi:Home_5G", H + 1, 50, 0), new("", "virtual:x:VPN", H, 90, 0)]);
        t.S.SetPref("wifi:Home_5G", null, "wifi:Home", null);
        t.S.SetPref("wifi:Home", "البيت", null, null);
        var r = Report.Build(t.S, Day, TimeZoneInfo.Utc);
        Assert.Equal(150, r.Total.Rx);
        Assert.Equal("البيت", Assert.Single(r.Networks).Name);
        Assert.Equal(24, r.Series.Count);
        Assert.Equal(50, r.Series[1].Bytes.Rx);
    }

    [Fact]
    public void AppsFollowTheSameFiltersAndAddUp()
    {
        const long mb = 1 << 20;
        using var t = new TempStore("pc");
        var d = Days.Of(Day.Start); var id = t.S.DeviceId;
        t.S.SaveOwn([Wifi("Home"), new("sim:x", Kinds.Mobile, "SIM", 1)], [new("", "wifi:Home", H, 100 * mb, 0), new("", "sim:x", H, 50 * mb, 0)]);
        t.S.SaveOwnApps([new("win:zen.exe", "Zen", 1)], [new("", "wifi:Home", "win:zen.exe", d, 70 * mb, 0), new("", "wifi:Home", "win:zen.exe", d - 1, 9 * mb, 0),
            new("", "sim:x", "win:zen.exe", d, 10 * mb, 0), new("", "sim:x", "win:tg.exe", d, 40 * mb, 0)]);
        Report R(Filter f) => Report.Build(t.S, Day, TimeZoneInfo.Utc, f);
        Assert.Equal([("win:zen.exe", 80 * mb), ("win:tg.exe", 40 * mb), ("", 30 * mb)], R(new()).Apps.Select(a => (a.Id, a.Bytes.Rx)));
        Assert.Equal(["win:tg.exe", "win:zen.exe"], R(new(id, Kinds.Mobile)).Apps.Select(a => a.Id));
        var one = R(new(App: "win:zen.exe"));
        Assert.Equal((80 * mb, Step.Day, 2), (one.Total.Rx, one.Step, one.Networks.Count));
        Assert.Equal("wifi:Home", Report.HomeWifi(t.S, Day.Start, TimeZoneInfo.Utc));
    }

    [Fact]
    public void MergeLoopsEnd()
    {
        using var t = new TempStore("pc");
        t.S.SaveOwn([Wifi("A"), Wifi("B")], [new("", "wifi:A", H, 1, 0), new("", "wifi:B", H, 2, 0)]);
        t.S.SetPref("wifi:A", null, "wifi:B", null);
        t.S.SetPref("wifi:B", null, "wifi:A", null);
        Assert.Equal(3, Report.Build(t.S, Day, TimeZoneInfo.Utc).Total.Rx);
    }

    [Fact]
    public void HotspotCountsOnceInTheHouseholdOnly()
    {
        using var pc = new TempStore("pc");
        pc.S.Merge([new("phone", "Phone", "android", 1)], [new("sim:phone:1", Kinds.Mobile, "SIM", 1)], [], [new("phone", "sim:phone:1", H, 500, 0, 1)]);
        pc.S.SaveOwn([Wifi("MyPhone")], [new("", "wifi:MyPhone", H, 400, 0)]);
        Assert.Equal(900, Report.Build(pc.S, Day, TimeZoneInfo.Utc).Total.Rx);
        pc.S.SetPref("wifi:MyPhone", null, null, "phone");
        var r = Report.Build(pc.S, Day, TimeZoneInfo.Utc);
        Assert.Equal((500, 400), (r.Total.Rx, r.HotspotSkipped.Rx));
        Assert.Equal(400, Report.Build(pc.S, Day, TimeZoneInfo.Utc, new(pc.S.DeviceId)).Total.Rx);
        pc.S.HideDevice("phone", true); // the phone no longer counts it, so the laptop must
        Assert.Equal(400, Report.Build(pc.S, Day, TimeZoneInfo.Utc).Total.Rx);
    }
}

public class SyncTests
{
    static readonly long H = 495000;
    static async Task<(string, string)> Exchange(Store a, Store b, Household ha, Household hb)
    {
        using var l = new TcpListener(IPAddress.Loopback, 0);
        l.Start();
        using var c = new TcpClient();
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        var accept = l.AcceptTcpClientAsync(cts.Token);
        await c.ConnectAsync((IPEndPoint)l.LocalEndpoint, cts.Token);
        using var s = await accept;
        async Task<string> Run(Func<Task<string>> f, TcpClient x) { try { return await f(); } finally { x.Close(); } }
        var t1 = Run(() => SyncSession.Connect(c.GetStream(), a, ha, cts.Token), c);
        var t2 = Run(() => SyncSession.Serve(s.GetStream(), b, hb, cts.Token), s);
        return (await t1, await t2);
    }
    static void Add(Store s, string net, long hour, long rx) => s.SaveOwn([new("wifi:" + net, Kinds.Wifi, net, 1)], [new("", "wifi:" + net, hour, rx, 1)]);
    static List<UsageRow> All(Store s) => [.. s.Usage(0, long.MaxValue).OrderBy(u => u.Device).ThenBy(u => u.Network).ThenBy(u => u.Hour)];

    [Fact]
    public async Task ThreeDevicesConvergeThroughOne()
    {
        using var a = new TempStore("a"); using var b = new TempStore("b"); using var c = new TempStore("c");
        var h = Household.Create();
        Add(a.S, "Home", H, 100); Add(b.S, "Home", H, 200); Add(c.S, "Cafe", H, 300);
        var ids = await Exchange(a.S, b.S, h, h);
        Assert.Equal((b.S.DeviceId, a.S.DeviceId), ids);
        await Exchange(c.S, b.S, h, h);   // c never meets a
        await Exchange(a.S, b.S, h, h);
        Assert.Equal(3, All(a.S).Count);
        Assert.Equal(All(a.S), All(b.S)); Assert.Equal(All(a.S), All(c.S));
        for (var i = 0; i < 3; i++) await Exchange(b.S, a.S, h, h);
        Assert.Equal(600, All(a.S).Sum(u => u.Rx));
        Add(b.S, "Home", H, 250);
        await Exchange(b.S, a.S, h, h);
        Assert.Equal(650, All(a.S).Sum(u => u.Rx));
    }

    [Fact]
    public async Task AppsSyncUnlessNotShared()
    {
        using var a = new TempStore("a"); using var b = new TempStore("b"); using var c = new TempStore("c");
        var h = Household.Create();
        a.S.SaveOwnApps([new("win:a.exe", "A", 1)], [new("", "wifi:Home", "win:a.exe", 5, 10, 0)]);
        b.S.SaveOwnApps([new("win:b.exe", "B", 1)], [new("", "wifi:Home", "win:b.exe", 5, 20, 0)]);
        for (var i = 0; i < 2; i++) await Exchange(a.S, b.S, h, h);
        foreach (var s in new[] { a.S, b.S }) Assert.Equal((30, 2), (s.Apps(0, 9).Sum(x => x.Rx), s.AppNames().Count));
        c.S.SetMeta("set:shareApps", "0");
        c.S.SaveOwnApps([new("win:secret.exe", "S", 1)], [new("", "wifi:Home", "win:secret.exe", 5, 7, 0)]);
        await Exchange(c.S, a.S, h, h);
        Assert.Equal((30, 2), (a.S.Apps(0, 9).Sum(x => x.Rx), a.S.AppNames().Count));
    }

    [Fact]
    public async Task WrongCodeLearnsNothing()
    {
        using var a = new TempStore("a"); using var b = new TempStore("b");
        Add(b.S, "Home", H, 200);
        await Assert.ThrowsAnyAsync<Exception>(() => Exchange(a.S, b.S, Household.Create(), Household.Create()));
        Assert.Empty(All(a.S));
        Assert.Single(a.S.Devices());
    }

    [Fact]
    public async Task ServicesPairWithACodeAndStaySynced()
    {
        using var a = new TempStore("a"); using var b = new TempStore("b");
        Add(a.S, "Home", H, 100); Add(b.S, "Home", H, 200);
        await using var sa = new SyncService(a.S, x => x, x => x, discover: false);
        await using var sb = new SyncService(b.S, x => x, x => x, discover: false);
        await sa.StartAsync(); await sb.StartAsync();
        Assert.Equal(1, await sb.Join(Household.Parse(sa.Household.PairingText([$"127.0.0.1:{sa.Port}"]))!));
        Assert.Equal(All(a.S), All(b.S));
        Add(a.S, "Home", H + 1, 50);
        Assert.Equal(1, await sb.SyncNow());   // address remembered
        Assert.Equal(3, All(b.S).Count);
        await sb.Leave();
        Assert.Equal(200, All(b.S).Single().Rx);
        Assert.Equal(0, await sb.SyncNow());
    }

    [Theory]
    [InlineData("192.168.1.9", true)] [InlineData("10.1.1.1", true)] [InlineData("172.20.1.1", true)] [InlineData("::ffff:192.168.0.2", true)]
    [InlineData("172.32.0.1", false)] [InlineData("8.8.8.8", false)] [InlineData("2001:4860:4860::8888", false)] [InlineData("host", false)]
    public void OnlyLocalAddresses(string ip, bool ok) => Assert.Equal(ok, SyncService.IsLocal(ip));

    [Fact]
    public void PeerCannotRewriteOurRows()
    {
        using var a = new TempStore("a");
        Add(a.S, "Home", H, 100);
        a.S.Merge([], [], [], [new(a.S.DeviceId, "wifi:Home", H, 1, 1, 999)]);
        Assert.Equal(100, All(a.S).Single().Rx);
    }

    [Fact]
    public void CodesRoundTrip()
    {
        var h = Household.Create();
        foreach (var t in new[] { h.Code, h.Code.ToLowerInvariant().Replace('-', ' '), h.PairingText(["192.168.1.5:47815"]) })
            Assert.Equal(h.Secret, Household.Parse(t)!.Household.Secret);
        Assert.Equal(["10.0.0.2:1", "10.0.0.3:2"], Household.Parse(h.PairingText(["10.0.0.2:1", "10.0.0.3:2"]))!.Hosts);
        foreach (var bad in new[] { "", "hello", h.Code[..^1], h.Code[..^1] + "1" }) Assert.Null(Household.Parse(bad));
    }

    [Fact]
    public void SharedCryptoVector()
    {
        var v = JsonDocument.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "vectors", "crypto.json"))).RootElement;
        string S(string k) => v.GetProperty(k).GetString()!;
        var h = new Household(Convert.FromHexString(S("secret")));
        Assert.Equal(S("code"), h.Code);
        Assert.Equal(S("tag"), h.Tag);
        Assert.Equal(S("encKey"), Convert.ToHexStringLower(h.EncKey));
        var m = SyncCodec.Open(h, Convert.FromHexString(S("frame3")), 3, Convert.FromHexString(S("firstNonce")));
        Assert.Equal("aabb", m.From);
        Assert.Equal([495000, 123456789012, 42, 7], m.Usage!["aabb"]["wifi:البيت"].Single());
        Assert.ThrowsAny<CryptographicException>(() => SyncCodec.Open(h, Convert.FromHexString(S("frame3")), 2, Convert.FromHexString(S("firstNonce"))));
    }
}
