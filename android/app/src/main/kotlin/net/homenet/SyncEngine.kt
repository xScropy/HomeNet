package net.homenet

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.homenet.core.*
import java.net.*
import java.util.concurrent.ConcurrentHashMap

/** Finds the household's devices on the local network and keeps them in step. */
class SyncEngine(private val app: App) {
    private val store get() = app.store
    private val nsd = app.getSystemService(NsdManager::class.java)
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val one = Mutex()
    private val kicks = Channel<Unit>(Channel.CONFLATED)
    private val seen = ConcurrentHashMap<String, String>() // "ip:port" -> device id
    private var job: Job? = null
    private var server: ServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    @Volatile var household: Household = load(); private set
    @Volatile var port = 0; private set
    /** Separate from App.changes, which itself starts a sync. */
    val lastSync = kotlinx.coroutines.flow.MutableStateFlow(0L)

    // App-private storage, excluded from backup.
    private fun load(): Household = store.meta("secret")?.let { runCatching { Household(Base64.decode(it, Base64.NO_WRAP)) }.getOrNull() } ?: Household.create().also(::save)
    private fun save(h: Household) = store.setMeta("secret", Base64.encodeToString(h.secret, Base64.NO_WRAP))

    @Synchronized fun start() {
        if (job != null) return
        val s = runCatching { ServerSocket(PORT) }.getOrElse { ServerSocket(0) }
        server = s; port = s.localPort
        job = app.scope.launch(Dispatchers.IO) {
            launch { while (isActive) { val c = try { s.accept() } catch (_: SocketException) { break }; launch { serve(c) } } }
            launch { app.changes.drop(1).collect { kick() } }
            while (isActive) { withTimeoutOrNull(3 * 60_000L) { kicks.receive() }; delay(1500); runCatching { syncNow() } }
        }
        announce(); discover()
    }
    @Synchronized fun stop() { job?.cancel(); job = null; runCatching { server?.close() }; quiet() }
    private fun quiet() {
        registration?.let { runCatching { nsd.unregisterService(it) } }; registration = null
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }; discovery = null
    }
    fun kick() { kicks.trySend(Unit) }

    private fun serve(c: Socket) = c.use {
        runCatching {
            if (!SyncSession.isLocal(it.inetAddress)) return@runCatching
            it.soTimeout = 30_000
            store.notePeer(SyncSession.serve(it.getInputStream(), it.getOutputStream(), store, household), null); lastSync.value = System.currentTimeMillis()
        }
    }

    private fun announce() {
        val info = NsdServiceInfo().apply { serviceName = store.deviceId.take(12); serviceType = TYPE; port = this@SyncEngine.port; setAttribute("t", household.tag); setAttribute("id", store.deviceId) }
        registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = Unit; override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) = Unit; override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) = Unit
        }.also { runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, it) } }
    }

    private fun discover() {
        val queue = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        // Older Androids resolve only one service at a time.
        app.scope.launch { for (i in queue) withTimeoutOrNull(8000) { resolve(i) }?.let { r ->
            val id = r.attributes["id"]?.toString(Charsets.UTF_8); val tag = r.attributes["t"]?.toString(Charsets.UTF_8)
            @Suppress("DEPRECATION") val host = r.host
            if (tag == household.tag && id != null && id != store.deviceId && host is Inet4Address) { seen["${host.hostAddress}:${r.port}"] = id; kick() }
        } }
        discovery = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(i: NsdServiceInfo) { queue.trySend(i) }
            override fun onServiceLost(i: NsdServiceInfo) = Unit; override fun onDiscoveryStarted(t: String) = Unit
            override fun onDiscoveryStopped(t: String) { queue.close() }
            override fun onStartDiscoveryFailed(t: String, e: Int) { queue.close() }; override fun onStopDiscoveryFailed(t: String, e: Int) = Unit
        }.also { runCatching { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, it) } }
    }
    private suspend fun resolve(i: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { k ->
        @Suppress("DEPRECATION") nsd.resolveService(i, object : NsdManager.ResolveListener {
            override fun onServiceResolved(r: NsdServiceInfo) { if (k.isActive) k.resumeWith(Result.success(r)) }
            override fun onResolveFailed(r: NsdServiceInfo, e: Int) { if (k.isActive) k.resumeWith(Result.success(null)) }
        })
    }

    @Suppress("DEPRECATION") private fun lan() = cm.allNetworks.firstOrNull { n -> cm.getNetworkCapabilities(n)?.let { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) } == true }
    fun hosts(): List<String> = lan()?.let { cm.getLinkProperties(it) }?.linkAddresses.orEmpty().map { it.address }.filterIsInstance<Inet4Address>().map { "${it.hostAddress}:$port" }

    suspend fun syncNow(): Int = one.withLock { withContext(Dispatchers.IO) {
        val net = lan() ?: return@withContext 0 // never over mobile data
        val met = HashSet<String>()
        for (t in (seen.keys + store.peers().map { it.address }).filter { it.isNotEmpty() }.distinct()) {
            if (seen[t]?.let { it in met } == true) continue
            try {
                val (ip, p) = t.split(':'); val addr = InetAddress.getByName(ip)
                if (!SyncSession.isLocal(addr)) continue
                net.socketFactory.createSocket().use {
                    it.connect(InetSocketAddress(addr, p.toInt()), 4000); it.soTimeout = 30_000
                    val id = SyncSession.connect(it.getInputStream(), it.getOutputStream(), store, household)
                    store.notePeer(id, t); met += id
                }
            } catch (e: Exception) { if (e is CancellationException) throw e; seen.remove(t) }
        }
        if (met.isNotEmpty()) lastSync.value = System.currentTimeMillis()
        met.size
    } }

    suspend fun join(code: PairingCode): Int {
        // Another household's data must not follow us into this one.
        if (code.household.tag != household.tag) store.forgetOthers()
        household = code.household; save(household); seen.clear()
        code.hosts.forEach { seen[it] = "" }
        if (job != null) { quiet(); announce(); discover() }
        return syncNow()
    }
    fun leave() { household = Household.create().also(::save); seen.clear(); store.forgetOthers(); if (job != null) { quiet(); announce(); discover() } }

    companion object { const val PORT = 47815; const val TYPE = "_homenet._tcp" }
}
