using System.Net.NetworkInformation;
using Windows.Networking.Connectivity;

namespace HomeNet.Core;

/// <summary>Reads the usage Windows itself records per network. Needs no admin rights and no background counter.</summary>
public static class UsageReader
{
    /// <summary>Windows keeps 60 days, and silently answers zero when asked for more. One hour of margin.</summary>
    public static readonly TimeSpan History = TimeSpan.FromDays(60) - TimeSpan.FromHours(1);
    /// <summary>Windows writes recent hours late, so each refresh reads them again.</summary>
    static readonly TimeSpan Overlap = TimeSpan.FromHours(48);

    public static long ClampStart(long? lastReadHour, DateTimeOffset now)
    {
        var oldest = Hours.Ceil(now - History);
        return lastReadHour is { } h ? Math.Max(oldest, h - (long)Overlap.TotalHours) : oldest;
    }

    /// <param name="all">
    /// True reads every saved network. False reads only those connected now or named in <paramref name="recent"/>,
    /// which is enough between full reads because an unconnected network cannot grow.
    /// </param>
    public static async Task<int> RefreshAsync(Store store, bool all, HashSet<string> recent, CancellationToken ct = default)
    {
        var now = DateTimeOffset.UtcNow;
        var last = store.GetMeta("lastReadHour");
        all |= last == null;
        var (networks, rows) = await ReadAsync(store.DeviceId, ClampStart(last == null ? null : long.Parse(last), now), now,
            p => { var on = p.GetNetworkConnectivityLevel() != NetworkConnectivityLevel.None; lock (recent) { if (on) recent.Add(p.ProfileName); return all || recent.Contains(p.ProfileName); } }, ct);
        var changed = store.SaveOwn(networks, rows);
        // Only a full read moves the mark, so a network seen briefly between two partial reads is still caught.
        if (all) { store.SetMeta("lastReadHour", Hours.Floor(now).ToString()); lock (recent) recent.Clear(); }
        return changed;
    }

    public static async Task<(List<Network>, List<UsageRow>)> ReadAsync(string deviceId, long fromHour, DateTimeOffset now,
        Func<ConnectionProfile, bool>? include = null, CancellationToken ct = default)
    {
        var adapters = Adapters();
        var networks = new Dictionary<string, Network>();
        var sums = new Dictionary<(string, long), Bytes>();
        // Each query costs about a second however much it returns, so ask once per network, a few at a time.
        using var gate = new SemaphoreSlim(6);
        var reads = await Task.WhenAll(NetworkInformation.GetConnectionProfiles().Where(p => include?.Invoke(p) ?? true).Select(async p =>
        {
            await gate.WaitAsync(ct);
            try { return (Net: Identify(p, deviceId, adapters, now.ToUnixTimeMilliseconds()), Rows: await HourlyAsync(p, fromHour, now, ct)); }
            finally { gate.Release(); }
        }));
        foreach (var (net, list) in reads)
            foreach (var (hour, b) in list)
            {
                networks[net.Key] = net;
                // Two profiles can share one SSID ("Home" and "Home 2").
                sums[(net.Key, hour)] = sums.GetValueOrDefault((net.Key, hour)) + b;
            }
        return ([.. networks.Values], [.. sums.Select(s => new UsageRow(deviceId, s.Key.Item1, s.Key.Item2, s.Value.Rx, s.Value.Tx))]);
    }

    static async Task<List<(long, Bytes)>> HourlyAsync(ConnectionProfile p, long from, DateTimeOffset now, CancellationToken ct)
    {
        var states = new NetworkUsageStates { Roaming = TriStates.DoNotCare, Shared = TriStates.DoNotCare };
        var list = await p.GetNetworkUsageAsync(Hours.Time(from), now, DataUsageGranularity.PerHour, states).AsTask(ct);
        return [.. list.Select((u, i) => (from + i, new Bytes((long)u.BytesReceived, (long)u.BytesSent))).Where(x => x.Item2.Total > 0)];
    }

    static Dictionary<Guid, string> Adapters() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(i => Guid.TryParse(i.Id, out _)).ToDictionary(i => Guid.Parse(i.Id), i => i.Description);
    internal static Network Identify(ConnectionProfile p, string dev, long at) => Identify(p, dev, Adapters(), at);

    static readonly string[] VirtualMarks = ["virtual", "vmware", "hyper-v", "tap-", "tun", "wireguard", "tailscale", "zerotier", "vpn", "loopback"];

    public static bool LooksVirtual(string description) =>
        VirtualMarks.Any(m => description.Contains(m, StringComparison.OrdinalIgnoreCase));

    static Network Identify(ConnectionProfile p, string dev, Dictionary<Guid, string> adapters, long at)
    {
        if (p.IsWlanConnectionProfile)
        {
            string? ssid = null;
            try { ssid = p.WlanConnectionProfileDetails?.GetConnectedSsid(); } catch (Exception) { /* name below */ }
            var name = string.IsNullOrEmpty(ssid) ? p.ProfileName : ssid;
            return new("wifi:" + name, Kinds.Wifi, name, at);
        }
        if (p.IsWwanConnectionProfile) return new($"sim:{dev}:{p.ProfileName}", Kinds.Mobile, p.ProfileName, at);
        var description = p.NetworkAdapter is { } a ? adapters.GetValueOrDefault(a.NetworkAdapterId, "") : "";
        return LooksVirtual(description + " " + p.ProfileName)
            ? new($"virtual:{dev}:{p.ProfileName}", Kinds.Virtual, p.ProfileName, at)
            : new($"eth:{dev}:{p.ProfileName}", Kinds.Ethernet, p.ProfileName, at);
    }
}
