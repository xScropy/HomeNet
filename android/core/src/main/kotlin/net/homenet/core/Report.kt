package net.homenet.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

data class Share(val id: String, val name: String, val kind: String, val bytes: Bytes)
/** [devices] are those it was used on, most first. An empty [id] is what the systems did not attribute to an app. */
data class AppShare(val id: String, val name: String, val devices: List<String>, val bytes: Bytes)
data class Point(val start: LocalDateTime, val bytes: Bytes)
enum class Step { HOUR, DAY, MONTH }
/** With no [device], the household: hotspot traffic counts once. [kind] is wifi or mobile. [network] is a key after merges. */
data class Filter(val device: String? = null, val kind: String? = null, val network: String? = null, val app: String? = null)

data class Report(val total: Bytes, val devices: List<Share>, val networks: List<Share>, val apps: List<AppShare>, val series: List<Point>, val step: Step, val hotspotSkipped: Bytes) {
    companion object {
        fun build(store: Storage, range: DayRange, zone: ZoneId, f: Filter = Filter()): Report {
            val devices = store.devices().associateBy { it.id }
            val networks = store.networks().associateBy { it.key }
            val prefs = store.prefs().associateBy { it.key }
            // Bounded, so two networks merged into each other cannot loop.
            fun resolve(k: String): String { var key = k; repeat(8) { key = prefs[key]?.into?.ifEmpty { null } ?: return key }; return key }
            /** The network to count under, null to leave out, or "" when a hotspot's phone already counted it. */
            fun place(device: String, net: String): String? {
                val d = devices[device] ?: return null
                if (if (f.device != null) device != f.device else d.hidden) return null
                val kind = networks[net]?.kind
                if (kind == Kinds.VIRTUAL || (f.kind != null && kind != f.kind)) return null
                val key = resolve(net)
                if (f.network != null && key != f.network) return null
                if (f.device == null) {
                    val owner = prefs[net]?.hotspot?.ifEmpty { null } ?: prefs[key]?.hotspot?.ifEmpty { null }
                    if (owner != null && owner != device && devices[owner]?.hidden == false) return ""
                }
                return key
            }

            var total = Bytes(); var skipped = Bytes()
            val byDevice = HashMap<String, Bytes>(); val byNetwork = HashMap<String, Bytes>()
            val byHour = HashMap<Long, Bytes>(); val byDay = HashMap<LocalDate, Bytes>()
            fun count(device: String, key: String, b: Bytes) { total += b; byDevice.merge(device, b, Bytes::plus); byNetwork.merge(key, b, Bytes::plus) }

            val byApp = HashMap<String, HashMap<String, Bytes>>()
            for (a in store.apps(range.start.toEpochDay(), range.end.toEpochDay())) {
                if (f.app != null && a.app != f.app) continue
                val b = Bytes(a.rx, a.tx); if (b.total == 0L) continue
                val key = place(a.device, a.network); if (key.isNullOrEmpty()) continue
                byApp.getOrPut(a.app) { HashMap() }.merge(a.device, b, Bytes::plus)
                if (f.app != null) { count(a.device, key, b); byDay.merge(LocalDate.ofEpochDay(a.day), b, Bytes::plus) }
            }
            val hours = Periods.hours(range, zone)
            if (f.app == null) for (u in store.usage(hours.first, hours.last + 1)) {
                val b = Bytes(u.rx, u.tx); if (b.total == 0L) continue
                val key = place(u.device, u.network) ?: continue
                if (key == "") { skipped += b; continue }
                count(u.device, key, b); byHour.merge(u.hour, b, Bytes::plus)
            }

            val names = store.appNames().associate { it.app to it.name }
            val apps = byApp.map { (id, on) -> AppShare(id, names[id] ?: id.substringAfter(':'), on.entries.sortedByDescending { it.value.total }.map { it.key }, on.values.fold(Bytes(), Bytes::plus)) }.sortedByDescending { it.bytes.total }.toMutableList()
            // Shown, so the list adds up to the total instead of quietly missing some.
            val rest = total - apps.fold(Bytes()) { s, a -> s + a.bytes }
            if (f.app == null && rest.total > maxOf(1L shl 20, total.total / 200)) apps += AppShare("", "", emptyList(), rest)

            val step = if (range.days <= 1 && f.app == null) Step.HOUR else if (range.days <= 93) Step.DAY else Step.MONTH
            fun local(h: Long) = LocalDateTime.ofInstant(Instant.ofEpochSecond(h * 3600), zone)
            val series = if (step == Step.HOUR) hours.map { Point(local(it), byHour[it] ?: Bytes()) } else {
                for ((h, b) in byHour) byDay.merge(local(h).toLocalDate(), b, Bytes::plus)
                val sums = java.util.TreeMap<LocalDateTime, Bytes>()
                var d = range.start
                while (d < range.end) { sums.merge((if (step == Step.DAY) d else d.withDayOfMonth(1)).atStartOfDay(), byDay[d] ?: Bytes(), Bytes::plus); d = d.plusDays(1) }
                sums.map { Point(it.key, it.value) }
            }
            return Report(total,
                byDevice.map { (k, v) -> Share(k, devices.getValue(k).name, devices.getValue(k).kind, v) }.sortedByDescending { it.bytes.total },
                byNetwork.map { (k, v) -> Share(k, nameOf(k, networks, prefs), networks[k]?.kind ?: Kinds.OTHER, v) }.sortedByDescending { it.bytes.total },
                apps, series, step, skipped)
        }

        /** Empty when the system never said which network it was; the UI names it. */
        fun nameOf(key: String, networks: Map<String, Network>, prefs: Map<String, Pref>): String =
            prefs[key]?.name?.ifEmpty { null } ?: networks[key]?.name ?: ""

        /** The Wi-Fi the owner chose, or the one most devices use, then the busiest. */
        fun homeWifi(store: Storage, today: LocalDate, zone: ZoneId): String? {
            val prefs = store.prefs().associateBy { it.key }
            prefs["home"]?.into?.ifEmpty { null }?.let { return it }
            val r = DayRange(today.minusDays(59), today.plusDays(1)); val all = build(store, r, zone, Filter(kind = Kinds.WIFI))
            val used = all.devices.flatMap { d -> build(store, r, zone, Filter(d.id, Kinds.WIFI)).networks.map { it.id } }.groupingBy { it }.eachCount()
            return all.networks.filter { it.id.startsWith("wifi:") }.maxWithOrNull(compareBy({ used[it.id] ?: 0 }, { it.bytes.total }))?.id
        }
    }
}
