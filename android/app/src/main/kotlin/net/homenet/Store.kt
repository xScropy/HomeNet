package net.homenet

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import net.homenet.core.*
import java.util.UUID

data class Peer(val id: String, val address: String, val last: Long)

/** Local copy of every linked device's usage. Same tables as the Windows app. */
class Store(ctx: Context, name: String? = "homenet.db", private val shareApps: () -> Boolean = { true }, private val onChange: () -> Unit = {}) : SQLiteOpenHelper(ctx, name, null, 2), Storage {
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
    override fun onCreate(db: SQLiteDatabase) {
        for (s in listOf(
            "CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT NOT NULL)",
            "CREATE TABLE devices(id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, at INTEGER NOT NULL, hidden INTEGER NOT NULL)",
            "CREATE TABLE networks(key TEXT PRIMARY KEY, kind TEXT NOT NULL, name TEXT NOT NULL, at INTEGER NOT NULL)",
            "CREATE TABLE prefs(key TEXT PRIMARY KEY, name TEXT, into_key TEXT, hotspot TEXT, at INTEGER NOT NULL)",
            "CREATE TABLE usage(device TEXT NOT NULL, network TEXT NOT NULL, hour INTEGER NOT NULL, rx INTEGER NOT NULL, tx INTEGER NOT NULL, rev INTEGER NOT NULL, PRIMARY KEY(device, network, hour)) WITHOUT ROWID",
            "CREATE INDEX usage_hour ON usage(hour)", "CREATE INDEX usage_rev ON usage(device, rev)",
            // What the service saw, used to divide the system's totals. Local only.
            "CREATE TABLE observed(kind TEXT NOT NULL, key TEXT NOT NULL, hour INTEGER NOT NULL, rx INTEGER NOT NULL, tx INTEGER NOT NULL, PRIMARY KEY(kind, key, hour))",
            "CREATE TABLE coverage(hour INTEGER PRIMARY KEY, ms INTEGER NOT NULL)",
        )) db.execSQL(s)
        createApps(db)
        val id = UUID.randomUUID().toString().replace("-", "")
        db.execSQL("INSERT INTO meta VALUES('deviceId',?)", arrayOf(id))
        val model = Build.MODEL.let { if (it.startsWith(Build.MANUFACTURER, true)) it else "${Build.MANUFACTURER.replaceFirstChar(Char::uppercase)} $it" }
        db.execSQL("INSERT INTO devices VALUES(?,?,'android',?,0)", arrayOf<Any>(id, model, System.currentTimeMillis()))
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { if (old < 2) createApps(db) }
    private fun createApps(db: SQLiteDatabase) = listOf(
        "CREATE TABLE app_names(app TEXT PRIMARY KEY, name TEXT NOT NULL, at INTEGER NOT NULL)",
        "CREATE TABLE apps(device TEXT NOT NULL, network TEXT NOT NULL, app TEXT NOT NULL, day INTEGER NOT NULL, rx INTEGER NOT NULL, tx INTEGER NOT NULL, rev INTEGER NOT NULL, PRIMARY KEY(device, network, app, day)) WITHOUT ROWID",
        "CREATE INDEX apps_day ON apps(day)", "CREATE INDEX apps_rev ON apps(device, rev)").forEach(db::execSQL)

    private fun <T> read(sql: String, vararg a: Any, map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, a.map { it.toString() }.toTypedArray()).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }
    private fun SQLiteDatabase.run(sql: String, vararg a: Any?): Int = compileStatement(sql).use { s ->
        a.forEachIndexed { i, v -> when (v) { null -> s.bindNull(i + 1); is Long -> s.bindLong(i + 1, v); is Int -> s.bindLong(i + 1, v.toLong()); else -> s.bindString(i + 1, v.toString()) } }
        s.executeUpdateDelete()
    }
    private fun <T> tx(f: SQLiteDatabase.() -> T): T { val db = writableDatabase; db.beginTransaction(); try { return db.f().also { db.setTransactionSuccessful() } } finally { db.endTransaction() } }

    override val deviceId: String by lazy { meta("deviceId")!! }
    fun meta(k: String): String? = read("SELECT v FROM meta WHERE k=?", k) { it.getString(0) }.firstOrNull()
    fun setMeta(k: String, v: String) { writableDatabase.run("INSERT OR REPLACE INTO meta VALUES(?,?)", k, v) }

    override fun devices() = read("SELECT id,name,kind,at,hidden FROM devices ORDER BY name") { Device(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4) != 0) }
    override fun networks() = read("SELECT key,kind,name,at FROM networks") { Network(it.getString(0), it.getString(1), it.getString(2), it.getLong(3)) }
    override fun prefs() = read("SELECT key,name,into_key,hotspot,at FROM prefs") { Pref(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4)) }
    private fun row(c: Cursor) = UsageRow(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3), c.getLong(4), c.getLong(5))
    override fun usage(fromHour: Long, toHour: Long) = read("SELECT device,network,hour,rx,tx,rev FROM usage WHERE hour>=? AND hour<?", fromHour, toHour, map = ::row)
    override fun usageAbove(device: String, rev: Long) = read("SELECT device,network,hour,rx,tx,rev FROM usage WHERE device=? AND rev>?", device, rev, map = ::row)
    override fun have() = read("SELECT device, MAX(rev) FROM usage GROUP BY device") { it.getString(0) to it.getLong(1) }.toMap()
    fun hasOwnUsage() = read("SELECT 1 FROM usage WHERE device=? LIMIT 1", deviceId) { 1 }.isNotEmpty()

    /**
     * Sets this device's networks for each hour in [hours] to exactly [rows]. Networks no longer in an hour become
     * zero, not deleted, so peers learn about it. An hour whose new total is clearly lower is left alone: the system
     * only drops old hours, it never takes usage back.
     */
    fun replaceOwn(networks: Collection<Network>, hours: LongRange, rows: Collection<UsageRow>): Int {
        val wanted = rows.filter { it.hour in hours }.groupBy { it.hour }
        val n = tx {
            var n = 0
            for (w in networks) n += run("INSERT INTO networks VALUES(?,?,?,?) ON CONFLICT(key) DO UPDATE SET kind=excluded.kind,name=excluded.name,at=excluded.at WHERE excluded.kind<>kind OR excluded.name<>name", w.key, w.kind, w.name, w.at)
            val had = usage(hours.first, hours.last + 1).filter { it.device == deviceId }.groupBy { it.hour }
            val rev = (meta("rev")?.toLong() ?: 0) + 1
            var changed = 0
            for (h in wanted.keys + had.keys) {
                val new = wanted[h].orEmpty().associateBy { it.network }; val old = had[h].orEmpty().associateBy { it.network }
                if (new.values.sumOf { it.rx + it.tx } < old.values.sumOf { it.rx + it.tx } * 9 / 10) continue
                for (k in new.keys + old.keys) {
                    val rx = new[k]?.rx ?: 0; val t = new[k]?.tx ?: 0; val o = old[k]
                    if (rx == (o?.rx ?: 0L) && t == (o?.tx ?: 0L)) continue
                    changed += run("INSERT OR REPLACE INTO usage VALUES(?,?,?,?,?,?)", deviceId, k, h, rx, t, rev)
                }
            }
            if (changed > 0) run("INSERT OR REPLACE INTO meta VALUES('rev',?)", rev)
            n + changed
        }
        if (n > 0) onChange()
        return n
    }

    override fun appNames() = read("SELECT app,name,at FROM app_names") { AppName(it.getString(0), it.getString(1), it.getLong(2)) }
    override fun sharedAppNames() = if (shareApps()) appNames() else read("SELECT app,name,at FROM app_names WHERE app IN (SELECT app FROM apps WHERE device<>?)", deviceId) { AppName(it.getString(0), it.getString(1), it.getLong(2)) }
    private fun appRow(c: Cursor) = AppRow(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getLong(5), c.getLong(6))
    override fun apps(fromDay: Long, toDay: Long) = read("SELECT device,network,app,day,rx,tx,rev FROM apps WHERE day>=? AND day<?", fromDay, toDay, map = ::appRow)
    override fun appsAbove(device: String, rev: Long) = read("SELECT device,network,app,day,rx,tx,rev FROM apps WHERE device=? AND rev>?", device, rev, map = ::appRow)
    override fun haveApps() = read("SELECT device, MAX(rev) FROM apps GROUP BY device") { it.getString(0) to it.getLong(1) }.toMap().let { if (shareApps()) it else it - deviceId }

    /** Sets this device's apps for each day in [days] to exactly [rows], under the same rules as [replaceOwn]. */
    fun replaceOwnApps(names: Collection<AppName>, days: LongRange, rows: Collection<AppRow>): Int {
        val wanted = rows.filter { it.day in days }.groupBy { it.day }
        val n = tx {
            val now = System.currentTimeMillis(); var n = 0
            for (a in names) run("INSERT INTO app_names VALUES(?,?,?) ON CONFLICT(app) DO UPDATE SET name=excluded.name,at=excluded.at WHERE excluded.name<>name", a.app, a.name, now)
            val had = apps(days.first, days.last + 1).filter { it.device == deviceId }.groupBy { it.day }; val rev = (meta("rev")?.toLong() ?: 0) + 1
            for (d in wanted.keys + had.keys) {
                val new = wanted[d].orEmpty().associateBy { it.network to it.app }; val old = had[d].orEmpty().associateBy { it.network to it.app }
                if (new.values.sumOf { it.rx + it.tx } < old.values.sumOf { it.rx + it.tx } * 9 / 10) continue
                for (k in new.keys + old.keys) {
                    val rx = new[k]?.rx ?: 0; val t = new[k]?.tx ?: 0; val o = old[k]
                    if (rx != (o?.rx ?: 0L) || t != (o?.tx ?: 0L)) n += run("INSERT OR REPLACE INTO apps VALUES(?,?,?,?,?,?,?)", deviceId, k.first, k.second, d, rx, t, rev)
                }
            }
            if (n > 0) run("INSERT OR REPLACE INTO meta VALUES('rev',?)", rev)
            n
        }
        if (n > 0) onChange()
        return n
    }
    override fun mergeApps(names: List<AppName>, rows: Sequence<AppRow>): Int {
        val n = tx {
            var n = 0
            for (a in names) n += run("INSERT INTO app_names VALUES(?,?,?) ON CONFLICT(app) DO UPDATE SET name=excluded.name,at=excluded.at WHERE excluded.at>at", a.app, a.name, a.at)
            for (r in rows) if (r.device != deviceId) n += run("INSERT INTO apps VALUES(?,?,?,?,?,?,?) ON CONFLICT(device,network,app,day) DO UPDATE SET rx=excluded.rx,tx=excluded.tx,rev=excluded.rev WHERE excluded.rev>rev", r.device, r.network, r.app, r.day, r.rx, r.tx, r.rev)
            n
        }
        if (n > 0) onChange()
        return n
    }

    fun observe(kind: String, key: String, parts: List<Pair<Long, Bytes>>) = tx {
        for ((h, b) in parts) run("INSERT INTO observed VALUES(?,?,?,?,?) ON CONFLICT(kind,key,hour) DO UPDATE SET rx=rx+excluded.rx, tx=tx+excluded.tx", kind, key, h, b.rx, b.tx)
    }
    fun cover(fromMs: Long, toMs: Long) = tx {
        var t = fromMs
        while (t < toMs) { val h = Math.floorDiv(t, HOUR_MS); val e = minOf(toMs, (h + 1) * HOUR_MS); run("INSERT INTO coverage VALUES(?,?) ON CONFLICT(hour) DO UPDATE SET ms=ms+excluded.ms", h, e - t); t = e }
        run("DELETE FROM coverage WHERE hour<?", toMs / HOUR_MS - 24 * 8); run("DELETE FROM observed WHERE hour<?", toMs / HOUR_MS - 24 * 8)
    }
    fun observed(kind: String, hour: Long) = read("SELECT key,rx,tx FROM observed WHERE kind=? AND hour=?", kind, hour) { it.getString(0) to Bytes(it.getLong(1), it.getLong(2)) }.toMap()
    fun coverage(hour: Long) = read("SELECT ms FROM coverage WHERE hour=?", hour) { it.getLong(0) }.firstOrNull() ?: 0

    override fun merge(devices: List<Device>, networks: List<Network>, prefs: List<Pref>, usage: Sequence<UsageRow>): Int {
        val n = tx {
            var n = 0
            for (d in devices) n += run("INSERT INTO devices VALUES(?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,kind=excluded.kind,at=excluded.at,hidden=excluded.hidden WHERE excluded.at>at", d.id, d.name, d.kind, d.at, if (d.hidden) 1 else 0)
            for (w in networks) n += run("INSERT INTO networks VALUES(?,?,?,?) ON CONFLICT(key) DO UPDATE SET kind=excluded.kind,name=excluded.name,at=excluded.at WHERE excluded.at>at", w.key, w.kind, w.name, w.at)
            for (p in prefs) n += run("INSERT INTO prefs VALUES(?,?,?,?,?) ON CONFLICT(key) DO UPDATE SET name=excluded.name,into_key=excluded.into_key,hotspot=excluded.hotspot,at=excluded.at WHERE excluded.at>at", p.key, p.name, p.into, p.hotspot, p.at)
            for (u in usage) if (u.device != deviceId)
                n += run("INSERT INTO usage VALUES(?,?,?,?,?,?) ON CONFLICT(device,network,hour) DO UPDATE SET rx=excluded.rx,tx=excluded.tx,rev=excluded.rev WHERE excluded.rev>rev", u.device, u.network, u.hour, u.rx, u.tx, u.rev)
            n
        }
        if (n > 0) onChange()
        return n
    }

    fun editDevice(id: String, f: (Device) -> Device) { val d = devices().first { it.id == id }; merge(listOf(f(d).copy(at = maxOf(System.currentTimeMillis(), d.at + 1))), emptyList(), emptyList(), emptySequence()) }
    fun setPref(p: Pref) { val old = prefs().firstOrNull { it.key == p.key }?.at ?: 0; merge(emptyList(), emptyList(), listOf(p.copy(at = maxOf(System.currentTimeMillis(), old + 1))), emptySequence()) }

    fun peers() = read("SELECT k,v FROM meta WHERE k LIKE 'peer:%'") { c -> c.getString(1).split('|').let { Peer(c.getString(0).drop(5), it[1], it[0].toLong()) } }
    fun notePeer(id: String, address: String?) = setMeta("peer:$id", "${System.currentTimeMillis()}|${address ?: peers().firstOrNull { it.id == id }?.address ?: ""}")
    fun forgetOthers() {
        tx {
            run("DELETE FROM usage WHERE device<>?", deviceId); run("DELETE FROM apps WHERE device<>?", deviceId); run("DELETE FROM app_names WHERE app NOT IN (SELECT app FROM apps)"); run("DELETE FROM devices WHERE id<>?", deviceId)
            run("DELETE FROM networks WHERE key NOT IN (SELECT network FROM usage)"); run("DELETE FROM meta WHERE k LIKE 'peer:%'")
        }
        onChange()
    }
    companion object { const val HOUR_MS = 3_600_000L }
}
