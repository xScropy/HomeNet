using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using Windows.Devices.Enumeration;
using Windows.Networking.ServiceDiscovery.Dnssd;
using Windows.Networking.Sockets;

namespace HomeNet.Core;

/// <summary>Finds the household's devices on the local network and keeps them in step.</summary>
public sealed class SyncService : IAsyncDisposable
{
    public const int PreferredPort = 47815;
    const string ServiceType = "_homenet._tcp";
    readonly Store _store;
    readonly CancellationTokenSource _stop = new();
    readonly SemaphoreSlim _one = new(1), _kick = new(0, 1);
    readonly Dictionary<string, string> _seen = []; // "ip:port" -> device id
    readonly bool _discover;
    StreamSocketListener? _listener;
    DeviceWatcher? _watcher;
    Task? _loop;
    public Household Household { get; private set; }
    public int Port { get; private set; }

    /// <param name="protect">Encrypts the secret at rest. Identity in tests.</param>
    public SyncService(Store store, Func<byte[], byte[]> protect, Func<byte[], byte[]> unprotect, bool discover = true)
    {
        (_store, _protect, _discover) = (store, protect, discover);
        Household? h = null;
        try { if (store.GetMeta("secret") is { } s) h = new(unprotect(Convert.FromBase64String(s))); }
        catch (Exception) { /* copied from another PC or account: start a new household */ }
        Household = h ?? Household.Create();
        if (h == null) Save();
    }
    readonly Func<byte[], byte[]> _protect;
    void Save() => _store.SetMeta("secret", Convert.ToBase64String(_protect(Household.Secret)));

    public async Task StartAsync()
    {
        _listener = new StreamSocketListener();
        _listener.ConnectionReceived += OnConnection;
        await Bind(PreferredPort);
        Port = int.Parse(_listener.Information.LocalPort);
        if (_discover)
        {
            try { await Announce(); } catch (Exception) { /* others can still be reached from here */ }
            Watch();
        }
        _store.Changed += Kick;
        _loop = Task.Run(Loop);
    }

    async Task Bind(int port)
    {
        // Without discovery (tests) stay on this machine, so the firewall never asks.
        var host = _discover ? null : new Windows.Networking.HostName("127.0.0.1");
        async Task On(string p) { if (host == null) await _listener!.BindServiceNameAsync(p); else await _listener!.BindEndpointAsync(host, p); }
        if (host == null) try { await On(port.ToString()); return; } catch (Exception) { /* taken: any free port will do */ }
        await On("");
    }

    async Task Announce()
    {
        var s = new DnssdServiceInstance($"{_store.DeviceId[..12]}.{ServiceType}.local", null, (ushort)Port);
        s.TextAttributes["t"] = Household.Tag;
        s.TextAttributes["id"] = _store.DeviceId;
        await s.RegisterStreamSocketListenerAsync(_listener);
    }

    void Watch()
    {
        const string ip = "System.Devices.IpAddress", port = "System.Devices.Dnssd.PortNumber", txt = "System.Devices.Dnssd.TextAttributes";
        _watcher = DeviceInformation.CreateWatcher(
            "System.Devices.AepService.ProtocolId:={4526e8c1-8aac-4153-9b16-55e86ada0e54} AND System.Devices.Dnssd.Domain:=\"local\" " +
            $"AND System.Devices.Dnssd.ServiceName:=\"{ServiceType}\"", [ip, port, txt], DeviceInformationKind.AssociationEndpointService);
        var props = new Dictionary<string, Dictionary<string, object>>();
        void Note(string id, IReadOnlyDictionary<string, object> p)
        {
            lock (props)
            {
                if (!props.TryGetValue(id, out var all)) props[id] = all = [];
                foreach (var (k, v) in p) if (v != null) all[k] = v;
                if (all.GetValueOrDefault(ip) is not string[] ips || !all.TryGetValue(port, out var pn)) return;
                var t = all.GetValueOrDefault(txt) as string[] ?? [];
                if (!t.Contains("t=" + Household.Tag) || t.Contains("id=" + _store.DeviceId)) return;
                var dev = t.FirstOrDefault(x => x.StartsWith("id="))?[3..] ?? "";
                lock (_seen) foreach (var a in ips) if (IPAddress.TryParse(a, out var addr) && addr.AddressFamily == AddressFamily.InterNetwork) _seen[$"{a}:{pn}"] = dev;
            }
            Kick();
        }
        _watcher.Added += (_, i) => Note(i.Id, i.Properties);
        _watcher.Updated += (_, u) => Note(u.Id, u.Properties);
        _watcher.Removed += (_, u) => { lock (props) props.Remove(u.Id); };
        // The watcher finishes one sweep and stops; start it again so devices that join later are found.
        _watcher.Stopped += (w, _) => { if (!_stop.IsCancellationRequested) w.Start(); };
        _watcher.EnumerationCompleted += async (w, _) => { try { await Task.Delay(30000, _stop.Token); w.Stop(); } catch (OperationCanceledException) { } };
        _watcher.Start();
    }

    async void OnConnection(StreamSocketListener _, StreamSocketListenerConnectionReceivedEventArgs e)
    {
        using var s = e.Socket;
        try
        {
            if (!IsLocal(s.Information.RemoteAddress.CanonicalName)) return;
            using var cts = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
            cts.CancelAfter(TimeSpan.FromSeconds(60));
            using var reg = cts.Token.Register(s.Dispose);
            using var io = new Duplex(s.InputStream.AsStreamForRead(), s.OutputStream.AsStreamForWrite());
            Done(await SyncSession.Serve(io, _store, Household, cts.Token), null);
        }
        catch (Exception) { /* wrong household, or the peer went away */ }
    }

    /// <summary>Private, link-local or loopback. Usage never leaves the local network.</summary>
    public static bool IsLocal(string address)
    {
        if (!IPAddress.TryParse(address, out var a)) return false;
        if (a.IsIPv4MappedToIPv6) a = a.MapToIPv4();
        if (IPAddress.IsLoopback(a) || a.IsIPv6LinkLocal || a.IsIPv6UniqueLocal) return true;
        var b = a.GetAddressBytes();
        return b.Length == 4 && (b[0] == 10 || (b[0] == 172 && b[1] is >= 16 and < 32) || (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254));
    }

    void Kick() { try { _kick.Release(); } catch (SemaphoreFullException) { } }

    async Task Loop()
    {
        while (!_stop.IsCancellationRequested)
        {
            try
            {
                await _kick.WaitAsync(TimeSpan.FromMinutes(3), _stop.Token);
                await Task.Delay(1500, _stop.Token); // let a burst of changes settle
                await SyncNow(_stop.Token);
            }
            catch (OperationCanceledException) { return; }
            catch (Exception) { /* next round */ }
        }
    }

    public async Task<int> SyncNow(CancellationToken ct = default)
    {
        await _one.WaitAsync(ct);
        try
        {
            string[] targets;
            lock (_seen) targets = [.. _seen.Keys];
            targets = [.. targets.Concat(_store.Peers().Select(p => p.Address)).Where(a => a != "").Distinct()];
            var met = new HashSet<string>();
            foreach (var t in targets)
            {
                lock (_seen) if (_seen.TryGetValue(t, out var known) && met.Contains(known)) continue;
                if (await TrySync(t, ct) is { } id) met.Add(id);
            }
            return met.Count;
        }
        finally { _one.Release(); }
    }

    async Task<string?> TrySync(string address, CancellationToken ct)
    {
        try
        {
            if (!IPEndPoint.TryParse(address, out var ep) || !IsLocal(ep.Address.ToString())) return null;
            using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            cts.CancelAfter(TimeSpan.FromSeconds(4));
            using var c = new TcpClient();
            await c.ConnectAsync(ep, cts.Token);
            cts.CancelAfter(TimeSpan.FromSeconds(60));
            var id = await SyncSession.Connect(c.GetStream(), _store, Household, cts.Token);
            Done(id, address);
            return id;
        }
        catch (Exception) when (!ct.IsCancellationRequested)
        {
            lock (_seen) _seen.Remove(address);
            return null;
        }
    }

    void Done(string id, string? address)
    {
        if (id != _store.DeviceId) _store.NotePeer(id, address);
    }

    /// <summary>Takes on the household of another device and tries the addresses in its code.</summary>
    public async Task<int> Join(PairingCode code)
    {
        // Another household's data must not follow us into this one.
        if (code.Household.Tag != Household.Tag) _store.ForgetOthers();
        Household = code.Household;
        Save();
        await Reannounce();
        lock (_seen) { _seen.Clear(); foreach (var h in code.Hosts) _seen[h] = ""; }
        return await SyncNow();
    }

    public async Task Leave()
    {
        Household = Household.Create();
        Save();
        lock (_seen) _seen.Clear();
        _store.ForgetOthers();
        await Reannounce();
    }

    async Task Reannounce()
    {
        if (!_discover || _listener == null) return;
        var old = _listener;
        old.ConnectionReceived -= OnConnection;
        old.Dispose();
        _listener = new StreamSocketListener();
        _listener.ConnectionReceived += OnConnection;
        await Bind(Port);
        Port = int.Parse(_listener.Information.LocalPort);
        try { await Announce(); } catch (Exception) { }
    }

    public List<string> Hosts() => [.. NetworkInterface.GetAllNetworkInterfaces()
        .Where(i => i.OperationalStatus == OperationalStatus.Up && i.GetIPProperties().GatewayAddresses.Count > 0 && !UsageReader.LooksVirtual(i.Description))
        .SelectMany(i => i.GetIPProperties().UnicastAddresses).Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork)
        .Select(a => $"{a.Address}:{Port}")];

    public async ValueTask DisposeAsync()
    {
        _stop.Cancel();
        _store.Changed -= Kick;
        try { _watcher?.Stop(); } catch (InvalidOperationException) { }
        _listener?.Dispose();
        if (_loop != null) await _loop;
    }

    sealed class Duplex(Stream r, Stream w) : Stream
    {
        public override bool CanRead => true; public override bool CanWrite => true; public override bool CanSeek => false;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
        public override int Read(byte[] b, int o, int n) => r.Read(b, o, n);
        public override ValueTask<int> ReadAsync(Memory<byte> b, CancellationToken ct = default) => r.ReadAsync(b, ct);
        public override void Write(byte[] b, int o, int n) => w.Write(b, o, n);
        public override ValueTask WriteAsync(ReadOnlyMemory<byte> b, CancellationToken ct = default) => w.WriteAsync(b, ct);
        public override void Flush() => w.Flush();
        public override Task FlushAsync(CancellationToken ct) => w.FlushAsync(ct);
        public override long Seek(long o, SeekOrigin s) => throw new NotSupportedException();
        public override void SetLength(long v) => throw new NotSupportedException();
        protected override void Dispose(bool d) { if (d) { r.Dispose(); w.Dispose(); } base.Dispose(d); }
    }
}
