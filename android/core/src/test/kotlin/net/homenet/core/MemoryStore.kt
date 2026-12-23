package net.homenet.core

class MemoryStore(override val deviceId: String, name: String = deviceId) : Storage {
    private val d = linkedMapOf(deviceId to Device(deviceId, name, "android", 1))
    private val n = LinkedHashMap<String, Network>(); private val p = LinkedHashMap<String, Pref>()
    private val u = LinkedHashMap<Triple<String, String, Long>, UsageRow>()
    private var rev = 0L
    fun add(net: String, hour: Long, rx: Long, tx: Long = 0, kind: String = Kinds.WIFI) {
        n[net] = Network(net, kind, net.substringAfter(':'), 1); u[Triple(deviceId, net, hour)] = UsageRow(deviceId, net, hour, rx, tx, ++rev)
    }
    private val names = LinkedHashMap<String, AppName>(); private val a = LinkedHashMap<List<Any>, AppRow>(); var shareApps = true
    fun addApp(net: String, app: String, day: Long, rx: Long) { names[app] = AppName(app, app, 1); a[listOf(deviceId, net, app, day)] = AppRow(deviceId, net, app, day, rx, 0, ++rev) }
    override fun appNames() = names.values.toList()
    override fun sharedAppNames() = names.values.filter { shareApps || a.values.any { r -> r.app == it.app && r.device != deviceId } }
    override fun apps(fromDay: Long, toDay: Long) = a.values.filter { it.day in fromDay until toDay }
    override fun appsAbove(device: String, rev: Long) = a.values.filter { it.device == device && it.rev > rev }
    override fun haveApps() = a.values.filter { shareApps || it.device != deviceId }.groupBy { it.device }.mapValues { e -> e.value.maxOf { it.rev } }
    override fun mergeApps(names: List<AppName>, rows: Sequence<AppRow>): Int {
        names.forEach { if (it.at > (this.names[it.app]?.at ?: -1)) this.names[it.app] = it }
        rows.forEach { val k = listOf(it.device, it.network, it.app, it.day); if (it.device != deviceId && it.rev > (a[k]?.rev ?: -1)) a[k] = it }
        return 0
    }
    override fun devices() = d.values.toList()
    override fun networks() = n.values.toList()
    override fun prefs() = p.values.toList()
    override fun usage(fromHour: Long, toHour: Long) = u.values.filter { it.hour in fromHour until toHour }
    override fun usageAbove(device: String, rev: Long) = u.values.filter { it.device == device && it.rev > rev }
    override fun have() = u.values.groupBy { it.device }.mapValues { e -> e.value.maxOf { it.rev } }
    override fun merge(devices: List<Device>, networks: List<Network>, prefs: List<Pref>, usage: Sequence<UsageRow>): Int {
        devices.forEach { if (it.at > (d[it.id]?.at ?: -1)) d[it.id] = it }
        networks.forEach { if (it.at > (n[it.key]?.at ?: -1)) n[it.key] = it }
        prefs.forEach { if (it.at > (p[it.key]?.at ?: -1)) p[it.key] = it }
        usage.forEach { val k = Triple(it.device, it.network, it.hour); if (it.device != deviceId && it.rev > (u[k]?.rev ?: -1)) u[k] = it }
        return 0
    }
}
