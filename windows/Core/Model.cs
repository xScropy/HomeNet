namespace HomeNet.Core;

public static class Kinds
{
    public const string Wifi = "wifi", Mobile = "mobile", Ethernet = "ethernet", Other = "other", Virtual = "virtual";
}

public sealed record Device(string Id, string Name, string Kind, long At, bool Hidden = false);
public sealed record Network(string Key, string Kind, string Name, long At);
public sealed record Pref(string Key, string? Name, string? Into, string? Hotspot, long At);
public sealed record UsageRow(string Device, string Network, long Hour, long Rx, long Tx, long Rev = 0);
public sealed record AppName(string App, string Name, long At);
/// <summary>Day is an epoch day in the device's time zone.</summary>
public sealed record AppRow(string Device, string Network, string App, long Day, long Rx, long Tx, long Rev = 0);
public readonly record struct Bytes(long Rx, long Tx)
{
    public long Total => Rx + Tx;
    public static Bytes operator -(Bytes a, Bytes b) => new(Math.Max(0, a.Rx - b.Rx), Math.Max(0, a.Tx - b.Tx));
    public static Bytes operator +(Bytes a, Bytes b) => new(a.Rx + b.Rx, a.Tx + b.Tx);
}

public static class Hours
{
    public static long Floor(DateTimeOffset t) => Math.DivRem(t.ToUnixTimeSeconds(), 3600, out _);
    public static long Ceil(DateTimeOffset t) => (t.ToUnixTimeSeconds() + 3599) / 3600;
    public static DateTimeOffset Time(long hour) => DateTimeOffset.FromUnixTimeSeconds(hour * 3600);
}

public static class Days
{
    static readonly int Epoch = new DateOnly(1970, 1, 1).DayNumber;
    public static long Of(DateOnly d) => d.DayNumber - Epoch;
    public static DateOnly Date(long day) => DateOnly.FromDayNumber((int)day + Epoch);
}
