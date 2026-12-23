package net.homenet.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

enum class PeriodKind { DAY, WEEK, MONTH, CUSTOM }

/** Local calendar days, end exclusive. */
data class DayRange(val start: LocalDate, val end: LocalDate) {
    val days get() = (end.toEpochDay() - start.toEpochDay()).toInt()
}

object Periods {
    fun of(kind: PeriodKind, day: LocalDate, weekStart: DayOfWeek, monthStartDay: Int): DayRange = when (kind) {
        PeriodKind.DAY -> DayRange(day, day.plusDays(1))
        PeriodKind.WEEK -> day.minusDays(((day.dayOfWeek.value - weekStart.value + 7) % 7).toLong()).let { DayRange(it, it.plusDays(7)) }
        PeriodKind.MONTH -> month(day, monthStartDay)
        PeriodKind.CUSTOM -> error("a custom range has no anchor day")
    }

    fun shift(r: DayRange, kind: PeriodKind, by: Int, weekStart: DayOfWeek, monthStartDay: Int): DayRange {
        if (kind == PeriodKind.CUSTOM) return DayRange(r.start.plusDays(by.toLong() * r.days), r.end.plusDays(by.toLong() * r.days))
        var cur = r
        repeat(kotlin.math.abs(by)) { cur = of(kind, if (by > 0) cur.end else cur.start.minusDays(1), weekStart, monthStartDay) }
        return cur
    }

    private fun month(d: LocalDate, startDay: Int): DayRange {
        var s = startIn(d, startDay)
        if (d < s) s = startIn(d.withDayOfMonth(1).minusDays(1), startDay)
        return DayRange(s, startIn(s.withDayOfMonth(1).plusMonths(1), startDay))
    }

    // A package renewing on the 31st renews on the last day of shorter months.
    private fun startIn(m: LocalDate, day: Int) = m.withDayOfMonth(day.coerceIn(1, m.lengthOfMonth()))

    /** First UTC hour of a local day. atStartOfDay moves past a midnight skipped by daylight saving. */
    fun startHour(day: LocalDate, zone: ZoneId): Long = Math.floorDiv(day.atStartOfDay(zone).toEpochSecond() + 3599, 3600L)
    fun hours(r: DayRange, zone: ZoneId): LongRange = startHour(r.start, zone) until startHour(r.end, zone)
}
