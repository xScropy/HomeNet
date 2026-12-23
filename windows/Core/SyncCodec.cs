using System.Buffers.Binary;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace HomeNet.Core;

public sealed record PairingCode(Household Household, List<string> Hosts);

/// <summary>The secret shared by the linked devices, and the keys made from it.</summary>
public sealed class Household
{
    const string Alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    const string Scheme = "homenet1:";
    readonly byte[] _secret;
    public byte[] EncKey { get; }
    public string Tag { get; }

    public Household(byte[] secret)
    {
        if (secret.Length != 20) throw new ArgumentException("secret must be 20 bytes");
        _secret = secret;
        EncKey = HMACSHA256.HashData(secret, "homenet1 enc"u8);
        Tag = Convert.ToHexStringLower(HMACSHA256.HashData(secret, "homenet1 tag"u8).AsSpan(0, 8));
    }

    public static Household Create() => new(RandomNumberGenerator.GetBytes(20));
    public byte[] Secret => [.. _secret];

    public string Code
    {
        get
        {
            var sb = new StringBuilder();
            int buf = 0, bits = 0;
            foreach (var b in _secret)
            {
                buf = (buf << 8 | b) & 0xFFFF; bits += 8;
                while (bits >= 5) { bits -= 5; sb.Append(Alphabet[buf >> bits & 31]); }
            }
            return string.Join('-', sb.ToString().Chunk(4).Select(c => new string(c)));
        }
    }

    public string PairingText(IEnumerable<string> hosts) => $"{Scheme}{Code.Replace("-", "")}?h={string.Join(',', hosts)}";

    /// <summary>Accepts the QR text or the typed code. Null when it is neither.</summary>
    public static PairingCode? Parse(string text)
    {
        text = text.Trim();
        if (text.StartsWith(Scheme, StringComparison.OrdinalIgnoreCase)) text = text[Scheme.Length..];
        var q = text.IndexOf("?h=", StringComparison.Ordinal);
        var hosts = q < 0 ? [] : text[(q + 3)..].Split(',', StringSplitOptions.RemoveEmptyEntries).ToList();
        var code = (q < 0 ? text : text[..q]).Where(c => c != '-' && !char.IsWhiteSpace(c)).ToArray();
        if (code.Length != 32) return null;
        var secret = new byte[20];
        int buf = 0, bits = 0, n = 0;
        foreach (var c in code)
        {
            var v = Alphabet.IndexOf(char.ToUpperInvariant(c));
            if (v < 0) return null;
            buf = (buf << 5 | v) & 0xFFFF; bits += 5;
            if (bits >= 8) { bits -= 8; secret[n++] = (byte)(buf >> bits); }
        }
        return new(new(secret), hosts);
    }
}

public sealed class Message
{
    public int V { get; set; } = 1;
    public string From { get; set; } = "";
    public Dictionary<string, long> Have { get; set; } = [];
    public List<Device>? Devices { get; set; }
    public List<Network>? Networks { get; set; }
    public List<Pref>? Prefs { get; set; }
    /// <summary>device -> network -> [hour, rx, tx, rev]</summary>
    public Dictionary<string, Dictionary<string, List<long[]>>>? Usage { get; set; }
    public Dictionary<string, long> HaveApps { get; set; } = [];
    public List<AppName>? AppNames { get; set; }
    /// <summary>device -> network -> app -> [day, rx, tx, rev]</summary>
    public Dictionary<string, Dictionary<string, Dictionary<string, List<long[]>>>>? Apps { get; set; }
}

public static class SyncCodec
{
    public const int HelloLimit = 64 * 1024, FrameLimit = 64 * 1024 * 1024;
    const long JsonLimit = 512L * 1024 * 1024;
    static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web) { DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull };

    static byte[] Aad(int n, byte[]? first) => Encoding.ASCII.GetBytes($"homenet1|{n}|{(first == null ? "" : Convert.ToHexStringLower(first))}");

    public static byte[] Seal(Household h, Message m, int n, byte[]? firstNonce)
    {
        using var ms = new MemoryStream();
        using (var gz = new GZipStream(ms, CompressionLevel.Optimal, true)) JsonSerializer.Serialize(gz, m, Json);
        return SealRaw(h.EncKey, ms.ToArray(), RandomNumberGenerator.GetBytes(12), Aad(n, firstNonce));
    }

    public static byte[] SealRaw(byte[] key, byte[] plain, byte[] nonce, byte[] aad)
    {
        var o = new byte[12 + plain.Length + 16];
        nonce.CopyTo(o, 0);
        using var aes = new AesGcm(key, 16);
        aes.Encrypt(nonce, plain, o.AsSpan(12, plain.Length), o.AsSpan(12 + plain.Length), aad);
        return o;
    }

    public static Message Open(Household h, byte[] frame, int n, byte[]? firstNonce)
    {
        if (frame.Length < 28) throw new InvalidDataException("short frame");
        var plain = new byte[frame.Length - 28];
        using var aes = new AesGcm(h.EncKey, 16);
        aes.Decrypt(frame.AsSpan(0, 12), frame.AsSpan(12, plain.Length), frame.AsSpan(12 + plain.Length), plain, Aad(n, firstNonce));
        using var gz = new GZipStream(new MemoryStream(plain), CompressionMode.Decompress);
        using var outp = new MemoryStream();
        var buf = new byte[81920];
        for (int r; (r = gz.Read(buf)) > 0;)
        {
            if (outp.Length + r > JsonLimit) throw new InvalidDataException("message too large");
            outp.Write(buf, 0, r);
        }
        var m = JsonSerializer.Deserialize<Message>(outp.GetBuffer().AsSpan(0, (int)outp.Length), Json) ?? throw new InvalidDataException();
        return m.V == 1 ? m : throw new InvalidDataException($"unsupported version {m.V}");
    }

    public static async Task WriteFrame(Stream s, byte[] frame, CancellationToken ct)
    {
        var len = new byte[4];
        BinaryPrimitives.WriteInt32BigEndian(len, frame.Length);
        await s.WriteAsync(len, ct);
        await s.WriteAsync(frame, ct);
        await s.FlushAsync(ct);
    }

    public static async Task<byte[]> ReadFrame(Stream s, int limit, CancellationToken ct)
    {
        var len = new byte[4];
        await s.ReadExactlyAsync(len, ct);
        var n = BinaryPrimitives.ReadInt32BigEndian(len);
        if (n < 28 || n > limit) throw new InvalidDataException("bad frame length");
        var b = new byte[n];
        await s.ReadExactlyAsync(b, ct);
        return b;
    }
}

/// <summary>One exchange over any stream, from either side.</summary>
public static class SyncSession
{
    static Message Hello(Store s) => new() { From = s.DeviceId, Have = s.Have(), HaveApps = s.HaveApps() };

    public static Message Delta(Store s, Message peer)
    {
        var m = Hello(s);
        m.Devices = s.Devices(); m.Networks = s.Networks(); m.Prefs = s.Prefs();
        m.AppNames = s.SharedAppNames();
        m.Usage = []; m.Apps = [];
        var have = peer.Have;
        foreach (var (dev, rev) in m.Have)
        {
            var known = have.GetValueOrDefault(dev);
            if (rev <= known) continue;
            m.Usage[dev] = s.UsageAbove(dev, known).GroupBy(u => u.Network)
                .ToDictionary(g => g.Key, g => g.Select(u => new[] { u.Hour, u.Rx, u.Tx, u.Rev }).ToList());
        }
        foreach (var (dev, rev) in m.HaveApps)
        {
            var known = peer.HaveApps.GetValueOrDefault(dev);
            if (rev <= known) continue;
            m.Apps[dev] = s.AppsAbove(dev, known).GroupBy(a => a.Network).ToDictionary(g => g.Key, g => g.GroupBy(a => a.App)
                .ToDictionary(x => x.Key, x => x.Select(a => new[] { a.Day, a.Rx, a.Tx, a.Rev }).ToList()));
        }
        return m;
    }

    static void Apply(Store s, Message m)
    {
        s.MergeApps(m.AppNames ?? [], (m.Apps ?? []).SelectMany(d => d.Value.SelectMany(n => n.Value.SelectMany(a => a.Value.Select(r => new AppRow(d.Key, n.Key, a.Key, r[0], r[1], r[2], r[3]))))));
        s.Merge(m.Devices ?? [], m.Networks ?? [], m.Prefs ?? [],
        (m.Usage ?? []).SelectMany(d => d.Value.SelectMany(n => n.Value.Select(r => new UsageRow(d.Key, n.Key, r[0], r[1], r[2], r[3])))));
    }

    /// <returns>The peer's device id.</returns>
    public static async Task<string> Connect(Stream io, Store store, Household h, CancellationToken ct)
    {
        var f1 = SyncCodec.Seal(h, Hello(store), 1, null);
        var first = f1[..12];
        await SyncCodec.WriteFrame(io, f1, ct);
        var reply = SyncCodec.Open(h, await SyncCodec.ReadFrame(io, SyncCodec.FrameLimit, ct), 2, first);
        Apply(store, reply);
        await SyncCodec.WriteFrame(io, SyncCodec.Seal(h, Delta(store, reply), 3, first), ct);
        SyncCodec.Open(h, await SyncCodec.ReadFrame(io, SyncCodec.HelloLimit, ct), 4, first);
        return reply.From;
    }

    public static async Task<string> Serve(Stream io, Store store, Household h, CancellationToken ct)
    {
        var f1 = await SyncCodec.ReadFrame(io, SyncCodec.HelloLimit, ct);
        var hello = SyncCodec.Open(h, f1, 1, null);
        var first = f1[..12];
        await SyncCodec.WriteFrame(io, SyncCodec.Seal(h, Delta(store, hello), 2, first), ct);
        Apply(store, SyncCodec.Open(h, await SyncCodec.ReadFrame(io, SyncCodec.FrameLimit, ct), 3, first));
        await SyncCodec.WriteFrame(io, SyncCodec.Seal(h, Hello(store), 4, first), ct);
        return hello.From;
    }
}
