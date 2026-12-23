package net.homenet

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.*
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.*
import net.homenet.core.*
import java.util.concurrent.TimeUnit

/**
 * Notes which network the phone is on, so the system's totals can be divided. It does not count traffic itself:
 * it reads the system's counters when the network changes and every ten minutes.
 */
class TrackerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }
    private var wifi: String? = null; private var iface: String? = null; private var sim: String? = null
    private var last: Pair<Attribution.Sample, Attribution.Sample>? = null
    private var simWatch: Any? = null

    private val wifiWatch = if (Build.VERSION.SDK_INT >= 31) object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onCapabilitiesChanged(n: android.net.Network, c: NetworkCapabilities) = onWifi((c.transportInfo as? WifiInfo)?.ssid, n)
        override fun onLost(n: android.net.Network) = onWifi(null, null)
    } else object : ConnectivityManager.NetworkCallback() {
        @Suppress("DEPRECATION") override fun onCapabilitiesChanged(n: android.net.Network, c: NetworkCapabilities) = onWifi(getSystemService(WifiManager::class.java).connectionInfo?.ssid, n)
        override fun onLost(n: android.net.Network) = onWifi(null, null)
    }

    private fun onWifi(raw: String?, n: android.net.Network?) {
        scope.launch {
            val name = raw?.takeIf { it != WifiManager.UNKNOWN_SSID }?.let { if (it.length > 1 && it.startsWith('"') && it.endsWith('"')) it.substring(1, it.length - 1) else it }
            val key = if (n == null) null else name?.let { "wifi:$it" } ?: app.collector.wifiUnknown
            if (key == wifi) return@launch // signal changes arrive here too
            sample()
            wifi = key; wifiNow = key
            iface = n?.let { cm.getLinkProperties(it)?.interfaceName } ?: iface
            last = null; sample() // the counter may belong to another interface now
            app.sync.kick()
        }
    }

    private fun counters(): Pair<Bytes, Bytes> {
        fun ok(v: Long) = maxOf(0, v)
        val mobile = Bytes(ok(TrafficStats.getMobileRxBytes()), ok(TrafficStats.getMobileTxBytes()))
        val i = iface
        val w = if (Build.VERSION.SDK_INT >= 31 && i != null) Bytes(ok(TrafficStats.getRxBytes(i)), ok(TrafficStats.getTxBytes(i)))
        else Bytes(ok(TrafficStats.getTotalRxBytes()), ok(TrafficStats.getTotalTxBytes())) - mobile
        return w to mobile
    }

    /** Credits what passed since the last sample to the network that was in use, then starts again from here. */
    private fun sample() {
        val (w, m) = counters(); val now = System.currentTimeMillis()
        last?.let { (a, b) ->
            val nw = Attribution.Sample(now, null, w); val nm = Attribution.Sample(now, null, m)
            // The clock was changed: nothing in between can be placed.
            if (now > a.timeMs && now - a.timeMs < 12 * Store.HOUR_MS) {
                a.key?.let { app.store.observe(Kinds.WIFI, it, Attribution.between(a, nw)) }
                b.key?.let { app.store.observe(Kinds.MOBILE, it, Attribution.between(b, nm)) }
                app.store.cover(a.timeMs, now)
            }
        }
        val id = if (Build.VERSION.SDK_INT >= 30) SubscriptionManager.getActiveDataSubscriptionId() else SubscriptionManager.getDefaultDataSubscriptionId()
        sim = if (id >= 0) app.collector.simKey(id) else null
        simNow = sim
        last = Attribution.Sample(now, wifi, w) to Attribution.Sample(now, sim, m)
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("usage", app.settings.text["channel"], NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        startForeground(1, notification(), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        running = true
        cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiWatch)
        if (Build.VERSION.SDK_INT >= 31) {
            val cb = object : TelephonyCallback(), TelephonyCallback.ActiveDataSubscriptionIdListener { override fun onActiveDataSubscriptionIdChanged(id: Int) { scope.launch { sample() } } }
            simWatch = cb; runCatching { getSystemService(TelephonyManager::class.java).registerTelephonyCallback(mainExecutor, cb) }
        }
        app.sync.start()
        scope.launch {
            sample()
            while (isActive) {
                app.collector.refresh()
                getSystemService(NotificationManager::class.java).notify(1, notification())
                delay(10 * 60_000L)
                sample()
            }
        }
    }

    private fun notification(): Notification {
        val t = app.settings.text
        val today = runCatching { app.report(PeriodKind.DAY, app.store.deviceId) }.getOrNull()
        return NotificationCompat.Builder(this, "usage").setSmallIcon(R.drawable.ic_stat).setOngoing(true).setSilent(true).setShowWhen(false)
            .setContentTitle("${t["today"]}: ${t.size(today?.total?.total ?: 0)}")
            .setContentText(today?.networks?.take(2)?.joinToString("  ·  ") { "${t.name(it)} ${t.size(it.bytes.total)}" })
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        // Permissions may have been granted since the callbacks were registered.
        if (i?.action == RESTART) { runCatching { cm.unregisterNetworkCallback(wifiWatch) }; cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiWatch); scope.launch { app.collector.refresh() } }
        return START_STICKY
    }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onDestroy() {
        running = false
        runCatching { cm.unregisterNetworkCallback(wifiWatch) }
        if (Build.VERSION.SDK_INT >= 31) (simWatch as? TelephonyCallback)?.let { getSystemService(TelephonyManager::class.java).unregisterTelephonyCallback(it) }
        runBlocking { scope.launch { runCatching { sample() } }.join() }
        scope.cancel(); app.sync.stop()
        super.onDestroy()
    }

    companion object {
        const val RESTART = "restart"
        @Volatile var running = false; private set
        @Volatile var wifiNow: String? = null; private set
        @Volatile var simNow: String? = null; private set
        fun start(ctx: Context, action: String? = null) {
            // Android may refuse a start from the background; the hourly worker tries again.
            runCatching { ctx.startForegroundService(Intent(ctx, TrackerService::class.java).setAction(action)) }
        }
    }
}

class BootReceiver : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (c.app.settings.get("setup", "") == "done") TrackerService.start(c) } }

class RefreshWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        if (app.settings.get("setup", "") != "done") return Result.success()
        if (!TrackerService.running) TrackerService.start(app)
        app.collector.refresh()
        return Result.success()
    }
    companion object {
        fun schedule(c: Context) { runCatching { WorkManager.getInstance(c).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(1, TimeUnit.HOURS).build()) } }
    }
}
