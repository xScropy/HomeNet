package net.homenet.core

import kotlinx.serialization.json.*
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.time.*
import kotlin.concurrent.thread
import kotlin.test.*

private fun vector(n: String) = Json.parseToJsonElement(File(System.getProperty("vectors"), n).readText()).jsonObject
private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
private fun unhex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class CoreTest {
    private val day = DayRange(LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 24))
    private val h = Periods.startHour(day.start, ZoneOffset.UTC)

    @Test fun periodsMatchSharedVectors() {
        for (e in vector("periods.json").getValue("cases").jsonArray.map { it.jsonObject }) {
            val week = e["weekStart"]?.jsonPrimitive?.int ?: 6
            val r = Periods.of(PeriodKind.valueOf(e.s("kind").uppercase()), LocalDate.parse(e.s("day")), DayOfWeek.of(if (week == 0) 7 else week), e["monthStart"]?.jsonPrimitive?.int ?: 1)
            assertEquals(DayRange(LocalDate.parse(e.s("start")), LocalDate.parse(e.s("end"))), r, e.toString())
            assertEquals(e.s("hours").toInt(), Periods.hours(r, ZoneId.of(e.s("tz"))).count(), e.toString())
        }
    }

    @Test fun cryptoMatchesSharedVector() {
        val v = vector("crypto.json"); val hh = Household(unhex(v.s("secret")))
        assertEquals(v.s("code"), hh.code); assertEquals(v.s("tag"), hh.tag); assertEquals(v.s("encKey"), hh.encKey.hex())
        val m = SyncCodec.open(hh, unhex(v.s("frame3")), 3, unhex(v.s("firstNonce")))
        assertEquals(listOf(495000L, 123456789012L, 42L, 7L), m.usage!!.getValue("aabb").getValue("wifi:البيت").single())
        assertFails { SyncCodec.open(hh, unhex(v.s("frame3")), 2, unhex(v.s("firstNonce"))) }
    }

    @Test fun codesRoundTrip() {
        val hh = Household.create()
        for (t in listOf(hh.code, hh.code.lowercase().replace('-', ' '), hh.pairingText(listOf("192.168.1.5:47815")))) assertContentEquals(hh.secret, Household.parse(t)!!.household.secret)
        assertEquals(listOf("a:1", "b:2"), Household.parse(hh.pairingText(listOf("a:1", "b:2")))!!.hosts)
        for (bad in listOf("", "hello", hh.code.dropLast(1), hh.code.dropLast(1) + "1")) assertNull(Household.parse(bad))
    }

    private fun exchange(a: Storage, b: Storage, hh: Household) = ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { l ->
        val t = thread { l.accept().use { SyncSession.serve(it.getInputStream(), it.getOutputStream(), b, hh) } }
        Socket(l.inetAddress, l.localPort).use { SyncSession.connect(it.getInputStream(), it.getOutputStream(), a, hh) }
        t.join()
    }

    @Test fun devicesConvergeWithoutDoubling() {
        val a = MemoryStore("a"); val b = MemoryStore("b"); val c = MemoryStore("c"); val hh = Household.create()
        a.add("wifi:Home", h, 100); b.add("wifi:Home", h, 200); c.add("wifi:Cafe", h, 300)
        exchange(a, b, hh); exchange(c, b, hh); repeat(3) { exchange(a, b, hh) }
        for (s in listOf(a, b, c)) assertEquals(600, Report.build(s, day, ZoneOffset.UTC).total.rx)
    }

    @Test fun hotspotMergeAndVpn() {
        val s = MemoryStore("pc")
        s.add("wifi:Phone", h, 400); s.add("wifi:A", h, 10); s.add("wifi:B", h, 5); s.add("virtual:pc:VPN", h, 99, kind = Kinds.VIRTUAL)
        s.merge(listOf(Device("phone", "P", "android", 1)), emptyList(), listOf(Pref("wifi:Phone", hotspot = "phone", at = 1), Pref("wifi:B", into = "wifi:A", at = 1)),
            sequenceOf(UsageRow("phone", "sim:phone:1", h, 500, 0, 1)))
        val r = Report.build(s, day, ZoneOffset.UTC)
        assertEquals(515, r.total.rx); assertEquals(400, r.hotspotSkipped.rx)
        assertEquals(15, r.networks.single { it.id == "wifi:A" }.bytes.rx)
        assertEquals(415, Report.build(s, day, ZoneOffset.UTC, Filter("pc")).total.rx)
    }

    // The layout of a real Android 17 phone, with made-up names and numbers.
    private val dump = """
        Active interfaces:
          iface=wlan0 ident=[{type=1, wifiNetworkKey="Home"wpa2-psk}]
        Dev stats:
          Pending bytes: 
          History since boot:
          ident=[{type=1, ratType=COMBINED, wifiNetworkKey="Home"wpa2-psk, metered=false, defaultNetwork=true, oemManaged=OEM_NONE, subId=-1}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=3600
              st=1766448000 rb=999 rp=1 tb=999 tp=1 op=0
        Xt stats:
          Pending bytes: 1234
          Complete history:
          ident=[{type=0, ratType=-2, subscriberId=602021..., metered=true, defaultNetwork=true, oemManaged=OEM_NONE, subId=3, transports={0}}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=3600
              st=1766448000 rb=1000 rp=1 tb=100 tp=1 op=0
              st=1766451600 rb=1500 rp=1 tb=150 tp=1 op=0
          ident=[{type=0, ratType=13, subscriberId=602021..., metered=true, defaultNetwork=true, oemManaged=OEM_NONE, subId=3, transports={0}}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=3600
              st=1766451600 rb=500 rp=1 tb=50 tp=1 op=0
          ident=[{type=0, ratType=13, subscriberId=602021..., metered=false, defaultNetwork=false, oemManaged=OEM_NONE, subId=3, transports={0}}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=3600
              st=1766451600 rb=12345 rp=1 tb=12345 tp=1 op=0
          ident=[{type=0, ratType=COMBINED, subscriberId=602031..., ROAMING, metered=true, defaultNetwork=false, oemManaged=OEM_NONE, subId=5}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=3600
              st=1766448000 rb=7 rp=1 tb=0 tp=0 op=0
          ident=[{type=1, ratType=COMBINED, wifiNetworkKey="بيت, "علي""wpa2-psk, metered=false, defaultNetwork=true, oemManaged=OEM_NONE, subId=-1}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=7200
              st=1766448000 rb=100 rp=1 tb=10 tp=1 op=0
          ident=[{type=1, ratType=COMBINED, wifiNetworkKey="Home"wpa2-psk, metered=false, defaultNetwork=true, oemManaged=OEM_NONE, subId=-1}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=3600
              st=1766448000 rb=50 rp=1 tb=5 tp=1 op=0
          ident=[{type=1, ratType=COMBINED, wifiNetworkKey="Home"wpa2-psk, metered=false, defaultNetwork=false, oemManaged=OEM_NONE, subId=-1}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=3600
              st=1766448000 rb=1 rp=1 tb=1 tp=1 op=0
          ident=[{type=17, ratType=COMBINED, metered=false, defaultNetwork=true, oemManaged=OEM_NONE, subId=-1}] uid=-1 set=ALL tag=0x0
            NetworkStatsHistory: bucketDuration=3600
              st=1766448000 rb=888 rp=1 tb=1 tp=1 op=0
        InterfaceMapHelper:
          {1=wlan0}
        UID stats:
          ident=[{type=1, wifiNetworkKey="Home"wpa2-psk, metered=false}] uid=1000 set=DEFAULT tag=0x0
            NetworkStatsHistory: bucketDuration=7200
              st=1766448000 rb=777 rp=1 tb=1 tp=1 op=0
    """.trimIndent()

    @Test fun readsNetworksAndSimsFromTheDump() {
        val rows = NetstatsDump.parse(dump.lineSequence()).rows; val h0 = 1766448000L / 3600
        fun at(i: Identity, hour: Long) = rows.single { it.identity == i && it.hour == hour }.bytes
        assertEquals(Bytes(2000, 200), at(Identity(Kinds.MOBILE, subId = 3, operator = "602021"), h0 + 1))
        assertEquals(Bytes(7, 0), at(Identity(Kinds.MOBILE, subId = 5, operator = "602031"), h0))
        assertEquals(Bytes(51, 6), at(Identity(Kinds.WIFI, ssid = "Home"), h0))
        assertEquals(Bytes(50, 5), at(Identity(Kinds.WIFI, ssid = "بيت, \"علي\""), h0 + 1))
        assertEquals(6, rows.size)
    }

    @Test fun readsAppsFromTheDump() {
        val h0 = 1766448000L / 3600; val apps = NetstatsDump.parse(dump.lineSequence()).apps
        assertEquals(listOf(h0 to 1000, h0 + 1 to 1000), apps.sortedBy { it.hour }.map { it.hour to it.uid })
        assertEquals(777, apps.sumOf { it.bytes.rx })
    }

    @Test fun appsFollowTheSameFiltersAndAddUp() {
        val mb = 1L shl 20; val s = MemoryStore("p"); val d = day.start.toEpochDay()
        s.add("wifi:Home", h, 100 * mb); s.add("sim:p:1", h, 50 * mb, kind = Kinds.MOBILE)
        s.addApp("wifi:Home", "android:yt", d, 70 * mb); s.addApp("wifi:Home", "android:yt", d - 1, 9 * mb); s.addApp("sim:p:1", "android:yt", d, 10 * mb); s.addApp("sim:p:1", "android:wa", d, 40 * mb)
        fun rep(f: Filter) = Report.build(s, day, ZoneOffset.UTC, f)
        assertEquals(listOf("android:yt" to 80 * mb, "android:wa" to 40 * mb, "" to 30 * mb), rep(Filter()).apps.map { it.id to it.bytes.rx })
        assertEquals(listOf("android:wa", "android:yt"), rep(Filter("p", Kinds.MOBILE)).apps.map { it.id })
        assertEquals(50 * mb, rep(Filter(kind = Kinds.MOBILE)).total.rx)
        val one = rep(Filter(app = "android:yt")); assertEquals(80 * mb, one.total.rx); assertEquals(Step.DAY, one.step); assertEquals(2, one.networks.size)
        assertEquals("wifi:Home", Report.homeWifi(s, day.start, ZoneOffset.UTC))
    }

    @Test fun appsSyncUnlessNotShared() {
        val a = MemoryStore("a"); val b = MemoryStore("b"); val hh = Household.create(); a.addApp("wifi:Home", "android:yt", 5, 10); b.addApp("wifi:Home", "win:zen.exe", 5, 20)
        repeat(2) { exchange(a, b, hh) }
        for (s in listOf(a, b)) { assertEquals(30, s.apps(0, 9).sumOf { it.rx }); assertEquals(2, s.appNames().size) }
        val c = MemoryStore("c"); c.shareApps = false; c.addApp("wifi:Home", "android:secret", 5, 7); exchange(c, a, hh)
        assertEquals(30, a.apps(0, 9).sumOf { it.rx }); assertTrue(a.appNames().none { "secret" in it.app })
    }

    @Test fun readsTheOlderFormat() {
        val rows = NetstatsDump.parse("""
            Xt stats:
              Complete history:
              ident=[{type=WIFI, subType=COMBINED, networkId="Home", metered=false, defaultNetwork=true}] uid=-1 set=ALL tag=0x0
                NetworkStatsHistory: bucketDuration=3600
                  st=1766448000 rb=5 rp=1 tb=6 tp=1 op=0
              ident=[{type=MOBILE, subType=COMBINED, subscriberId=602021..., metered=true, defaultNetwork=true}] uid=-1 set=ALL tag=0x0
                NetworkStatsHistory: bucketDuration=3600
                  st=1766448000 rb=7 rp=1 tb=8 tp=1 op=0
        """.trimIndent().lineSequence()).rows
        assertEquals(listOf(Identity(Kinds.WIFI, ssid = "Home"), Identity(Kinds.MOBILE, operator = "602021")), rows.map { it.identity })
    }

    @Test fun divisionAlwaysKeepsTheSystemTotal() {
        val r = kotlin.random.Random(7)
        repeat(5000) {
            val total = Bytes(r.nextLong(0, 5_000_000_000), r.nextLong(0, 500_000_000))
            val obs = (0 until r.nextInt(0, 4)).associate { "n$it" to Bytes(r.nextLong(0, 3_000_000_000), r.nextLong(0, 300_000_000)) }
            val out = Attribution.divide(total, obs, r.nextBoolean(), "?")
            assertEquals(total, out.values.fold(Bytes(), Bytes::plus)); assertTrue(out.values.all { it.rx >= 0 && it.tx >= 0 })
        }
    }

    @Test fun unobservedUsageIsNotGuessed() {
        val mb = 1_000_000L
        assertEquals(mapOf("?" to Bytes(500 * mb)), Attribution.divide(Bytes(500 * mb), emptyMap(), true, "?"))
        assertEquals(mapOf("A" to Bytes(100 * mb), "?" to Bytes(400 * mb)), Attribution.divide(Bytes(500 * mb), mapOf("A" to Bytes(100 * mb)), false, "?"))
        assertEquals(mapOf("A" to Bytes(500 * mb)), Attribution.divide(Bytes(500 * mb), mapOf("A" to Bytes(490 * mb)), true, "?"))
        assertEquals(setOf("A", "B"), Attribution.divide(Bytes(500 * mb), mapOf("A" to Bytes(300 * mb), "B" to Bytes(199 * mb)), false, "?").keys)
    }

    @Test fun samplesSpanHoursAndRestarts() {
        val t = 1766448000_000L; fun s(min: Long, rx: Long) = Attribution.Sample(t + min * 60_000, "A", Bytes(rx, 0))
        assertEquals(listOf(100L, 100L), Attribution.between(s(30, 1000), s(90, 1200)).map { it.second.rx })
        assertEquals(50L, Attribution.between(s(1, 1000), s(2, 50)).single().second.rx)
        assertTrue(Attribution.between(s(5, 10), s(5, 20)).isEmpty())
    }
}
