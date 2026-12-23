namespace HomeNet.Core;

public enum PeriodKind { Day, Week, Month, Custom }

/// <summary>Local calendar days, end exclusive.</summary>
public readonly record struct DayRange(DateOnly Start, DateOnly End)
{
    public int Days => End.DayNumber - Start.DayNumber;
}

public static class Periods
{
    public static DayRange For(PeriodKind kind, DateOnly day, DayOfWeek weekStart, int monthStartDay) => kind switch
    {
        PeriodKind.Day => new(day, day.AddDays(1)),
        PeriodKind.Week => Week(day, weekStart),
        PeriodKind.Month => Month(day, monthStartDay),
        _ => throw new ArgumentOutOfRangeException(nameof(kind))
    };

    public static DayRange Shift(DayRange r, PeriodKind kind, int by, DayOfWeek weekStart, int monthStartDay)
    {
        if (kind == PeriodKind.Custom) return new(r.Start.AddDays(by * r.Days), r.End.AddDays(by * r.Days));
        var cur = r;
        for (var i = 0; i < Math.Abs(by); i++)
            cur = For(kind, by > 0 ? cur.End : cur.Start.AddDays(-1), weekStart, monthStartDay);
        return cur;
    }

    static DayRange Week(DateOnly d, DayOfWeek first)
    {
        var s = d.AddDays(-(((int)d.DayOfWeek - (int)first + 7) % 7));
        return new(s, s.AddDays(7));
    }

    static DayRange Month(DateOnly d, int startDay)
    {
        var s = StartIn(d.Year, d.Month, startDay);
        if (d < s) { var p = new DateOnly(d.Year, d.Month, 1).AddDays(-1); s = StartIn(p.Year, p.Month, startDay); }
        var n = new DateOnly(s.Year, s.Month, 1).AddMonths(1);
        return new(s, StartIn(n.Year, n.Month, startDay));
    }

    // A package renewing on the 31st renews on the last day of shorter months.
    static DateOnly StartIn(int y, int m, int day) => new(y, m, Math.Clamp(day, 1, DateTime.DaysInMonth(y, m)));

    /// <summary>First UTC hour of a local day. Handles days whose midnight is skipped by daylight saving.</summary>
    public static long StartHour(DateOnly day, TimeZoneInfo tz)
    {
        var local = day.ToDateTime(TimeOnly.MinValue);
        while (tz.IsInvalidTime(local)) local = local.AddMinutes(30);
        // An ambiguous midnight happens twice: the day starts at the first, which has the larger offset.
        var offset = tz.IsAmbiguousTime(local) ? tz.GetAmbiguousTimeOffsets(local).Max() : tz.GetUtcOffset(local);
        return Hours.Ceil(new DateTimeOffset(local, offset));
    }

    public static (long From, long To) HourRange(DayRange r, TimeZoneInfo tz) => (StartHour(r.Start, tz), StartHour(r.End, tz));

    public static DateOnly Today(TimeZoneInfo tz, DateTimeOffset now) => DateOnly.FromDateTime(TimeZoneInfo.ConvertTime(now, tz).DateTime);
}
