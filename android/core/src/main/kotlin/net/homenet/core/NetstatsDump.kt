package net.homenet.core

/** One app (by uid) on one network in one two-hour bucket, given to the hours it covers. */
data class AppUsage(val identity: Identity, val uid: Int, val hour: Long, val bytes: Bytes)
data class Dump(val rows: List<SystemRow>, val apps: List<AppUsage>)

/** One network's bytes in one hour, as the Android system recorded them. */
data class SystemRow(val identity: Identity, val hour: Long, val bytes: Bytes)

data class Identity(val kind: String, val ssid: String? = null, val subId: Int? = null, val operator: String? = null)

/**
 * Reads the "Xt stats" history, and with --uid the "UID stats", from `dumpsys netstats --full` (AOSP NetworkStatsService.dump):
 *
 *     ident=[{type=1, ratType=COMBINED, wifiNetworkKey="Home"wpa2-psk, metered=false, ..., subId=-1}] uid=-1 set=ALL tag=0x0
 *       NetworkStatsHistory: bucketDuration=3600
 *         st=1766000000 rb=1 rp=1 tb=1 tp=1 op=0
 *
 * Android 12 and older print the Wi-Fi name as networkId="Home" and the type as a word.
 */
object NetstatsDump {
    private val bucket = Regex("""^st=(\d+) rb=(\d+) .*?tb=(\d+)""")
    private val wifiKey = Regex("""(?:wifiNetworkKey|networkId)=(.*?)(?:, (?:ROAMING|metered=)|\}|$)""")

    fun parse(lines: Sequence<String>): Dump {
        val sums = LinkedHashMap<Pair<Identity, Long>, Bytes>(); val apps = HashMap<Triple<Identity, Int, Long>, Bytes>()
        var section = 0; var id: Identity? = null; var uid = 0; var seconds = 3600L
        for (raw in lines) {
            val l = raw.trim()
            when {
                l.startsWith("st=") -> {
                    if (section == 0) continue
                    val i = id ?: continue
                    val (st, rb, tb) = bucket.find(l)?.destructured ?: continue
                    for ((h, b) in split(st.toLong(), seconds, Bytes(rb.toLong(), tb.toLong()))) if (b.total > 0) {
                        if (section == 1) sums.merge(i to h, b, Bytes::plus) else apps.merge(Triple(i, uid, h), b, Bytes::plus)
                    }
                }
                l.startsWith("ident=") -> if (section != 0) { id = identity(l); uid = l.substringAfter("] uid=", "").substringBefore(' ').toIntOrNull() ?: 0 }
                l.startsWith("NetworkStatsHistory: bucketDuration=") -> seconds = l.substringAfter('=').toLong()
                l.startsWith("Pending bytes") || l == "Complete history:" || l == "History since boot:" || l.isEmpty() -> {}
                else -> section = when { l.equals("Xt stats:", true) -> 1; l.equals("UID stats:", true) -> 2; else -> 0 }
            }
        }
        return Dump(sums.map { SystemRow(it.key.first, it.key.second, it.value) }, apps.map { AppUsage(it.key.first, it.key.second, it.key.third, it.value) })
    }

    private fun identity(l: String): Identity? {
        val set = l.substringAfter("ident=").substringBeforeLast(" uid=")
        fun field(n: String) = Regex("""\b$n=([^,}\]]+)""").find(set)?.groupValues?.get(1)
        return when (field("type")?.uppercase()) {
            "1", "WIFI" -> Identity(Kinds.WIFI, ssid = wifiKey.find(set)?.groupValues?.get(1)?.let(::ssid))
            // Unmetered mobile traffic is the operator's own (calls over 4G and the like). Android leaves it out of its
            // mobile total, and it does not use up a package.
            "0", "MOBILE" -> if (field("metered") == "false") null else Identity(Kinds.MOBILE, subId = field("subId")?.toIntOrNull()?.takeIf { it >= 0 },
                operator = field("subscriberId")?.takeWhile(Char::isDigit)?.ifEmpty { null })
            "9", "ETHERNET" -> Identity(Kinds.ETHERNET)
            "17", "VPN" -> null // the same bytes are counted on the real network
            else -> Identity(Kinds.OTHER)
        }
    }

    /** `"Home"wpa2-psk` -> `Home`. The name itself may hold quotes, so take the last one. */
    private fun ssid(key: String): String? =
        (if (key.startsWith('"') && key.lastIndexOf('"') > 0) key.substring(1, key.lastIndexOf('"')) else key).takeIf { it.isNotEmpty() && it != "null" && it != "<unknown ssid>" }

    /** Shares a bucket longer than an hour, or not on the hour, over the hours it covers. */
    internal fun split(start: Long, seconds: Long, b: Bytes): List<Pair<Long, Bytes>> {
        if (start % 3600 == 0L && seconds == 3600L) return listOf(start / 3600 to b)
        val out = ArrayList<Pair<Long, Bytes>>(); var left = b; var t = start; val end = start + seconds
        while (t < end) {
            val h = Math.floorDiv(t, 3600L); val stop = minOf(end, (h + 1) * 3600)
            val part = if (stop == end) left else (stop - t).toDouble().div(seconds).let { Bytes((b.rx * it).toLong(), (b.tx * it).toLong()) }
            out += h to part; left -= part; t = stop
        }
        return out
    }
}
