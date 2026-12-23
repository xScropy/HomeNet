package net.homenet

import android.app.Application
import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import net.homenet.core.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Goes up whenever stored data or settings change. */
    val changes = MutableStateFlow(0)
    val store by lazy { Store(this, shareApps = { settings.shareApps }) { changed() } }
    val settings by lazy { Settings(this) { changed() } }
    val collector by lazy { Collector(this) }
    val sync by lazy { SyncEngine(this) }
    fun changed() { synchronized(changes) { changes.value++ } }

    override fun onCreate() {
        super.onCreate()
        RefreshWorker.schedule(this)
        scope.launch { changes.drop(1).collectLatest { delay(1000); Widgets.updateAll(this@App) } }
    }
    fun report(kind: PeriodKind, device: String? = null) = Report.build(store, settings.range(kind), ZoneId.systemDefault(), Filter(device))
}
val Context.app get() = applicationContext as App

class Settings(ctx: Context, private val changed: () -> Unit) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun get(k: String, d: String) = p.getString(k, d)!!
    fun set(k: String, v: String) { p.edit().putString(k, v).apply(); changed() }
    val lang get() = get("lang", "ar")
    val theme get() = get("theme", "system")
    val monthStart get() = get("monthStart", "1").toInt()
    val weekStart: DayOfWeek get() = DayOfWeek.of(get("weekStart", "6").toInt())
    val decimal get() = get("units", "binary") == "decimal"
    val shareApps get() = get("shareApps", "1") == "1"
    val text get() = Text(lang == "ar", decimal)
    fun range(kind: PeriodKind, day: LocalDate = LocalDate.now()) = Periods.of(kind, day, weekStart, monthStart)
}
