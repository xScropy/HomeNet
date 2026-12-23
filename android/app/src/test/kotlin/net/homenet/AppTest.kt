package net.homenet

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import net.homenet.core.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StoreTest {
    private val store = Store(ApplicationProvider.getApplicationContext(), null); private val h = 500_000L
    private fun net(k: String) = Network(k, Kinds.WIFI, k, 1); private fun row(k: String, hour: Long, rx: Long) = UsageRow("", k, hour, rx, 0)
    private fun own() = store.usage(0, Long.MAX_VALUE).filter { it.rx > 0 }.associate { it.network to it.rx }

    @Test fun aLaterSplitReplacesTheUnidentifiedTotal() {
        store.replaceOwn(listOf(net("wifi?:x")), h..h, listOf(row("wifi?:x", h, 1000)))
        val rev = store.have().getValue(store.deviceId)
        store.replaceOwn(listOf(net("wifi:A"), net("wifi:B")), h..h, listOf(row("wifi:A", h, 600), row("wifi:B", h, 400)))
        assertEquals(mapOf("wifi:A" to 600L, "wifi:B" to 400L), own())
        // Peers must be told the old row is now zero.
        assertEquals(setOf("wifi?:x", "wifi:A", "wifi:B"), store.usageAbove(store.deviceId, rev).map { it.network }.toSet())
    }
    @Test fun hoursTheSystemHasDroppedAreKept() {
        store.replaceOwn(listOf(net("wifi:A")), h..h + 1, listOf(row("wifi:A", h, 1000), row("wifi:A", h + 1, 10)))
        store.replaceOwn(emptyList(), h..h + 1, listOf(row("wifi:A", h + 1, 20)))
        assertEquals(1020, store.usage(0, Long.MAX_VALUE).sumOf { it.rx })
        assertEquals(0, store.replaceOwn(emptyList(), h..h + 1, listOf(row("wifi:A", h + 1, 20))))
    }
    @Test fun syncsWithAnotherStore() {
        val other = Store(ApplicationProvider.getApplicationContext(), null); val hh = Household.create()
        store.replaceOwn(listOf(net("wifi:A")), h..h, listOf(row("wifi:A", h, 1000))); other.replaceOwn(listOf(net("wifi:A")), h..h, listOf(row("wifi:A", h, 500)))
        val s = java.net.ServerSocket(0); val t = kotlin.concurrent.thread { s.accept().use { SyncSession.serve(it.getInputStream(), it.getOutputStream(), other, hh) } }
        java.net.Socket("127.0.0.1", s.localPort).use { SyncSession.connect(it.getInputStream(), it.getOutputStream(), store, hh) }; t.join()
        for (x in listOf(store, other)) assertEquals(1500, x.usage(0, Long.MAX_VALUE).sumOf { it.rx })
        store.forgetOthers(); assertEquals(1000, store.usage(0, Long.MAX_VALUE).sumOf { it.rx })
    }
    @Test fun appsAreReplacedPerDayAndHiddenWhenNotShared() {
        fun a(net: String, app: String, day: Long, rx: Long) = AppRow("", net, app, day, rx, 0)
        fun sum() = store.apps(0, 100).filter { it.rx > 0 }.associate { it.network to it.rx }
        store.replaceOwnApps(listOf(AppName("android:yt", "YouTube", 1)), 5L..5L, listOf(a("wifi?:x", "android:yt", 5, 100)))
        store.replaceOwnApps(emptyList(), 5L..5L, listOf(a("wifi:A", "android:yt", 5, 60), a("wifi:B", "android:yt", 5, 40))); assertEquals(mapOf("wifi:A" to 60L, "wifi:B" to 40L), sum())
        store.replaceOwnApps(emptyList(), 5L..5L, emptyList()); assertEquals(2, sum().size)
        val quiet = Store(ApplicationProvider.getApplicationContext(), null, shareApps = { false }); quiet.replaceOwnApps(listOf(AppName("android:s", "S", 1)), 5L..5L, listOf(a("wifi:A", "android:s", 5, 9)))
        assertEquals(1, quiet.appNames().size); assertEquals(0, quiet.sharedAppNames().size); assertEquals(0, quiet.haveApps().size)
    }
    @Test fun coverageAndObservationsAddUp() {
        val t = 1_000_000 * Store.HOUR_MS
        store.cover(t + 1_800_000, t + Store.HOUR_MS + 600_000)
        assertEquals(1_800_000, store.coverage(1_000_000)); assertEquals(600_000, store.coverage(1_000_001))
        repeat(2) { store.observe(Kinds.WIFI, "wifi:A", listOf(1_000_000L to Bytes(5, 1))) }
        assertEquals(mapOf("wifi:A" to Bytes(10, 2)), store.observed(Kinds.WIFI, 1_000_000))
    }
}

/** Draws each screen with sample data to build/screens, for looking at. Fails only if a screen crashes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h1150dp-xhdpi")
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = rule.activity.app

    private fun sample() {
        val s = app.store; val now = LocalDate.now().atTime(20, 0).atZone(ZoneId.systemDefault()).toEpochSecond() / 3600; val r = kotlin.random.Random(3); val mb = 1L shl 20; val me = s.deviceId
        val nets = listOf(Network("wifi:Home_WiFi_5G", Kinds.WIFI, "Home_WiFi_5G", 1), Network("sim:$me:1", Kinds.MOBILE, "Vodafone", 1), Network("sim:$me:2", Kinds.MOBILE, "WE", 1), Network("wifi?:$me", Kinds.WIFI, "", 1))
        s.replaceOwn(nets, now - 1500..now, (0L..1500L).flatMap { b -> nets.mapIndexedNotNull { i, n -> if (r.nextInt(3) == 0) UsageRow("", n.key, now - b, r.nextLong(0, listOf(400, 90, 40, 20)[i] * mb), r.nextLong(0, 9 * mb)) else null } })
        s.editDevice(me) { it.copy(name = "موبايل أحمد") }
        s.merge(listOf(Device("pc", "LAPTOP-HOME", "windows", 1)), emptyList(), emptyList(), (0L..700L).asSequence().map { UsageRow("pc", nets[0].key, now - it, r.nextLong(0, 300 * mb), r.nextLong(0, 9 * mb), 1) })
        val day = LocalDate.now().toEpochDay(); val mine = listOf("com.google.android.youtube" to "YouTube", "com.whatsapp" to "WhatsApp", "com.facebook.katana" to "Facebook", "com.instagram.android" to "Instagram", "org.telegram.messenger" to "Telegram", "com.android.chrome" to "Chrome", "x.y" to "تطبيق بالعربي", "system" to "")
        s.replaceOwnApps(mine.map { AppName("android:" + it.first, it.second, 1) }, day - 60..day, (0L..60L).flatMap { b -> mine.flatMapIndexed { i, a -> nets.take(3).mapIndexed { j, n -> AppRow("", n.key, "android:" + a.first, day - b, r.nextLong(0, 260 * mb / (i + 1) / (j * 4 + 1)), mb) } } })
        s.mergeApps(listOf(AppName("win:zen.exe", "Zen Browser", 1), AppName("win:steam.exe", "Steam", 1)), (0L..29L).asSequence().flatMap { b -> sequenceOf(AppRow("pc", nets[0].key, "win:zen.exe", day - b, 900 * mb, mb, 1), AppRow("pc", nets[0].key, "win:steam.exe", day - b, 700 * mb, mb, 1)) })
        s.notePeer("pc", "192.168.1.5:47815")
    }
    private fun shot(name: String) {
        rule.waitForIdle(); Thread.sleep(300); rule.waitForIdle()
        val v = rule.activity.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); rule.runOnUiThread { v.draw(Canvas(b)) }
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun show(theme: String, lang: String, screen: String) = rule.setContent { Theme(Text(lang == "ar", false), theme == "dark") { when (screen) { "home" -> HomeScreen(0) {}; "link" -> LinkScreen(0) {}; "settings" -> SettingsScreen(0, {}, {}); else -> SetupScreen(0) {} } } }

    @Test fun deviceTab() { sample(); show("light", "ar", "home"); rule.onNodeWithText("شهر").performClick(); shot("device-all"); rule.onNodeWithText("داتا").performClick(); shot("device-data") }
    @Test fun homeTabAndOneApp() { sample(); show("dark", "ar", "home"); rule.onNodeWithText("شهر").performClick(); rule.onNodeWithText("البيت").performClick(); shot("home-tab"); rule.onNodeWithText("Zen Browser").performClick(); shot("home-app") }
    @Test fun homeEnglishDark() { sample(); show("dark", "en", "home"); rule.onNodeWithText("Week").performClick(); shot("home-en-dark") }
    @Test fun linkArabic() { sample(); show("light", "ar", "link"); shot("link-ar") }
    @Test fun settingsArabicDark() { sample(); show("dark", "ar", "settings"); shot("settings-ar-dark") }
    @Test fun englishScreens() { sample(); show("light", "en", "home"); rule.onNodeWithText("Month").performClick(); rule.onNodeWithText("Mobile data").performClick(); shot("home-en") }
    @Test fun englishSettings() { sample(); show("dark", "en", "settings"); shot("settings-en") }
    @Test fun setupEnglish() { show("light", "en", "setup"); shot("setup-en") }
    @Test fun setupArabic() { show("light", "ar", "setup"); shot("setup-ar") }
}
