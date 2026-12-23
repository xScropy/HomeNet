package net.homenet

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Process
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.homenet.core.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Brings the store up to date from the system's own record. */
class Collector(private val app: App) {
    private val store get() = app.store
    private val stats = app.getSystemService(NetworkStatsManager::class.java)
    private val one = Mutex()
    val importing = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    /** Shizuku is on but its reading gave nothing, so figures come from the public API. */
    val shizukuFailed = MutableStateFlow(false)
    var lastRead = 0L; private set

    val wifiUnknown get() = "wifi?:${store.deviceId}"
    val simUnknown get() = "sim?:${store.deviceId}"
    fun simKey(subId: Int) = "sim:${store.deviceId}:$subId"

    fun hasUsageAccess(): Boolean = app.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName) == AppOpsManager.MODE_ALLOWED

    private var lastApps = 0L
    /** [full] also reads apps through Shizuku, which is ten times the text, so the timer does it less often. */
    suspend fun refresh(full: Boolean = false) = one.withLock {
        try {
            val now = System.currentTimeMillis()
            if (ShizukuStats.ready()) {
                val apps = full || System.currentTimeMillis() - lastApps > 30 * 60_000
                val dump = ShizukuStats.read(app, apps); val rows = dump.rows
                shizukuFailed.value = rows.isEmpty()
                if (rows.isNotEmpty()) { saveDump(dump, now); if (apps) lastApps = now; done(); return@withLock }
            }
            importFile(now)
            if (!hasUsageAccess()) return@withLock
            // Hours Shizuku has already divided are better than what we can work out here.
            val exact = store.meta("exactHour")?.toLong() ?: 0
            recent(maxOf(now / Store.HOUR_MS - 47, exact), now)
            if (store.meta("imported") == null) { importing.value = true; history(now); store.setMeta("imported", "1") }
            appsToday(now)
            if (store.meta("appsImported") == null) { importing.value = true; appsHistory(now); store.setMeta("appsImported", "1") }
            done()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { error.value = e.message ?: e.javaClass.simpleName
        } finally { importing.value = false }
    }
    /**
     * The same record, copied once over a USB cable for phones without Shizuku (see README). Only this app and
     * a computer the owner has authorised can write to this folder.
     */
    private fun importFile(now: Long) {
        val f = app.getExternalFilesDir(null)?.resolve("netstats.txt")?.takeIf { it.exists() } ?: return
        // Deleting can be refused when the computer owns the file: never read the same copy twice.
        val mark = "${f.lastModified()}/${f.length()}"
        if (store.meta("importedFile") == mark) { f.delete(); return }
        val dump = f.useLines { NetstatsDump.parse(it) }
        if (dump.rows.isNotEmpty()) saveDump(dump, minOf(now, f.lastModified()))
        store.setMeta("importedFile", mark)
        f.delete()
    }
    private fun done() { lastRead = System.currentTimeMillis(); error.value = null; app.changed() }

    private fun total(kind: String, fromHour: Long, toHour: Long): Bytes {
        @Suppress("DEPRECATION") val type = if (kind == Kinds.WIFI) ConnectivityManager.TYPE_WIFI else ConnectivityManager.TYPE_MOBILE
        // Null means every SIM: since Android 10 only system apps may ask about one.
        val b = stats.querySummaryForDevice(type, null, fromHour * Store.HOUR_MS, toHour * Store.HOUR_MS) ?: return Bytes()
        return Bytes(b.rxBytes, b.txBytes)
    }

    private fun unknownNets(now: Long) = listOf(Network(wifiUnknown, Kinds.WIFI, "", now), Network(simUnknown, Kinds.MOBILE, "", now))

    private fun recent(from: Long, now: Long) {
        val last = now / Store.HOUR_MS
        val sims = sims().associate { simKey(it.first) to it.second }
        val nets = HashMap<String, Network>(); val rows = ArrayList<UsageRow>()
        for (kind in listOf(Kinds.WIFI, Kinds.MOBILE)) for (h in from..last) {
            val sum = total(kind, h, h + 1)
            if (sum.total == 0L) continue
            val elapsed = minOf(Store.HOUR_MS, now - h * Store.HOUR_MS)
            val unknown = if (kind == Kinds.WIFI) wifiUnknown else simUnknown
            for ((k, b) in Attribution.divide(sum, store.observed(kind, h), store.coverage(h) >= elapsed - 90_000, unknown)) {
                rows += UsageRow("", k, h, b.rx, b.tx)
                nets[k] = Network(k, kind, if (k == unknown) "" else if (kind == Kinds.WIFI) k.removePrefix("wifi:") else sims[k] ?: known(k), now)
            }
        }
        store.replaceOwn(nets.values, from..last, rows)
    }
    private fun known(key: String) = store.networks().firstOrNull { it.key == key }?.name ?: "SIM"

    /** Usage from before the app was installed: exact per hour, but not per network. Newest first. */
    private fun history(now: Long) {
        val last = now / Store.HOUR_MS - 48
        for (week in 0 until 13) {
            val to = last - week * 168; val from = to - 167
            val rows = ArrayList<UsageRow>()
            // Halving skips the quiet stretches, which are most of a phone's hours.
            fun dig(kind: String, a: Long, b: Long) {
                val t = total(kind, a, b)
                if (t.total == 0L) return
                if (b - a == 1L) { rows += UsageRow("", if (kind == Kinds.WIFI) wifiUnknown else simUnknown, a, t.rx, t.tx); return }
                val m = (a + b) / 2; dig(kind, a, m); dig(kind, m, b)
            }
            dig(Kinds.WIFI, from, to + 1); dig(Kinds.MOBILE, from, to + 1)
            store.replaceOwn(unknownNets(now), from..to, rows)
        }
    }

    // ---- apps, by day

    private val zone get() = ZoneId.systemDefault()
    private fun dayMs(day: Long) = LocalDate.ofEpochDay(day).atStartOfDay(zone).toInstant().toEpochMilli()
    private val labels = HashMap<Int, AppName>()

    /** Work profiles and cloned apps have their own uid range; they count with the app they are a copy of. */
    private fun appOf(uid: Int): AppName = labels.getOrPut(uid) {
        val id = if (uid >= 0) uid % 100_000 else uid
        if (id == NetworkStats.Bucket.UID_TETHERING) return@getOrPut AppName("android:tethering", "", 0)
        if (id < 0) return@getOrPut AppName("android:removed", "", 0)
        if (id < Process.FIRST_APPLICATION_UID) return@getOrPut AppName("android:system", "", 0)
        val pm = app.packageManager
        val pkgs = pm.getPackagesForUid(id) ?: return@getOrPut AppName("android:removed", "", 0)
        val pkg = pkgs.firstOrNull { pm.getLaunchIntentForPackage(it) != null } ?: pkgs.first()
        AppName("android:$pkg", runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg), 0)
    }

    private fun publicApps(kind: String, day: Long): Map<AppName, Bytes> {
        @Suppress("DEPRECATION") val type = if (kind == Kinds.WIFI) ConnectivityManager.TYPE_WIFI else ConnectivityManager.TYPE_MOBILE
        val out = HashMap<AppName, Bytes>(); val b = NetworkStats.Bucket()
        val s = stats.querySummary(type, null, dayMs(day), dayMs(day + 1)) ?: return out
        try { while (s.hasNextBucket()) { s.getNextBucket(b); out.merge(appOf(b.uid), Bytes(b.rxBytes, b.txBytes), Bytes::plus) } } finally { s.close() }
        return out.filterValues { it.total >= SMALL }
    }

    /**
     * The public API gives apps per transport, not per network. New usage goes to [current], or to the day's only
     * network, and what Shizuku has already divided is left as it is.
     */
    private fun addApps(day: Long, current: Map<String, String?>) {
        val had = store.apps(day, day + 1).filter { it.device == store.deviceId }.associateBy { it.network to it.app }.toMutableMap()
        val kinds = store.networks().associate { it.key to it.kind }; val names = ArrayList<AppName>()
        val used = store.usage(dayMs(day) / Store.HOUR_MS, dayMs(day + 1) / Store.HOUR_MS).filter { it.device == store.deviceId && it.rx + it.tx > 0 }.map { it.network }.toSet()
        for (kind in listOf(Kinds.WIFI, Kinds.MOBILE)) {
            val key = used.filter { kinds[it] == kind }.singleOrNull() ?: current[kind] ?: if (kind == Kinds.WIFI) wifiUnknown else simUnknown
            for ((a, total) in publicApps(kind, day)) {
                val more = total - had.values.filter { it.app == a.app && kinds[it.network] == kind }.fold(Bytes()) { s, r -> s + Bytes(r.rx, r.tx) }
                if (more.total == 0L) continue
                val o = had[key to a.app]
                had[key to a.app] = AppRow("", key, a.app, day, (o?.rx ?: 0) + more.rx, (o?.tx ?: 0) + more.tx); names += a
            }
        }
        store.replaceOwnApps(names, day..day, had.values)
    }
    private fun appsToday(now: Long) {
        val today = LocalDate.now(zone).toEpochDay()
        // Only a reading that follows closely on the last one says which network the difference used.
        val near = TrackerService.running && now - lastApps < 20 * 60_000; lastApps = now
        addApps(today - 1, emptyMap()); addApps(today, if (near) mapOf(Kinds.WIFI to TrackerService.wifiNow, Kinds.MOBILE to TrackerService.simNow) else emptyMap())
    }
    private fun appsHistory(now: Long) { val today = LocalDate.now(zone).toEpochDay(); for (d in today - 2 downTo today - 90) addApps(d, emptyMap()) }

    private fun saveApps(list: List<AppUsage>, place: (Identity) -> Pair<String, String>) {
        if (list.isEmpty()) return
        val sums = HashMap<Triple<String, AppName, Long>, Bytes>(); val days = HashMap<Long, Long>(); val keys = HashMap<Identity, String>()
        for (u in list) {
            val day = days.getOrPut(u.hour) { Instant.ofEpochSecond(u.hour * 3600).atZone(zone).toLocalDate().toEpochDay() }
            sums.merge(Triple(keys.getOrPut(u.identity) { place(u.identity).first }, appOf(u.uid), day), u.bytes, Bytes::plus)
        }
        val rows = sums.filterValues { it.total >= SMALL }.map { (k, b) -> AppRow("", k.first, k.second.app, k.third, b.rx, b.tx) }
        store.replaceOwnApps(sums.keys.map { it.second }.toSet(), days.values.min() + 1..days.values.max(), rows)
        store.setMeta("appsImported", "1")
    }

    internal fun saveDump(dump: Dump, now: Long) {
        val sims = sims(); val operators = operators()
        fun place(i: Identity): Pair<String, String> = when (i.kind) {
            Kinds.WIFI -> i.ssid?.let { "wifi:$it" to it } ?: (wifiUnknown to "")
            Kinds.MOBILE -> {
                // Older Androids print only the operator code; use it when a single SIM matches.
                val sub = i.subId ?: i.operator?.let { o -> operators.filterValues { it == o }.keys.singleOrNull() }
                if (sub == null) simUnknown to "" else simKey(sub) to (sims.firstOrNull { it.first == sub }?.second ?: "SIM $sub")
            }
            Kinds.ETHERNET -> "eth:${store.deviceId}:Ethernet" to "Ethernet"
            else -> "other:${store.deviceId}" to ""
        }
        val nets = HashMap<String, Network>(); val sums = HashMap<Pair<String, Long>, Bytes>()
        for (r in dump.rows) {
            val i = r.identity; val (key, name) = place(i)
            nets[key] = Network(key, i.kind, name, now)
            sums.merge(key to r.hour, r.bytes, Bytes::plus)
        }
        // The oldest hour may already be partly dropped by the system.
        val first = dump.rows.minOf { it.hour } + 1; val last = now / Store.HOUR_MS
        store.replaceOwn(nets.values, first..last, sums.map { (k, b) -> UsageRow("", k.first, k.second, b.rx, b.tx) })
        store.setMeta("exactHour", last.toString()); store.setMeta("imported", "1")
        saveApps(dump.apps, ::place)
    }

    private fun infos(): List<SubscriptionInfo> =
        if (app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) emptyList()
        else try { app.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty() } catch (_: SecurityException) { emptyList() }

    /** Subscription id to display name; the slot is added when both SIMs share a name. */
    fun sims(): List<Pair<Int, String>> = infos().let { all ->
        all.map { s -> val n = s.displayName?.toString()?.ifBlank { null } ?: s.carrierName?.toString() ?: "SIM"
            s.subscriptionId to if (all.count { it.displayName?.toString() == s.displayName?.toString() } > 1) "$n ${s.simSlotIndex + 1}" else n }
    }
    private companion object { const val SMALL = 10_240L }
    private fun operators(): Map<Int, String> = infos().associate { it.subscriptionId to "${it.mccString ?: ""}${it.mncString ?: ""}".take(6) }
}
