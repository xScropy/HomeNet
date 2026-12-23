package net.homenet

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as Sys
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch
import net.homenet.core.Household
import java.time.DayOfWeek
import java.time.format.TextStyle

object Setup {
    fun has(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun locationOn(c: Context) = c.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
    fun battery(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
    fun notify(c: Context) = Build.VERSION.SDK_INT < 33 || has(c, Manifest.permission.POST_NOTIFICATIONS)
    /** True: no figures at all. False: figures, but some cannot be attributed. Null: nothing missing. */
    fun missing(a: App): Boolean? = if (ShizukuStats.ready()) null else if (!a.collector.hasUsageAccess()) true
        else if (!has(a, Manifest.permission.ACCESS_BACKGROUND_LOCATION) || !has(a, Manifest.permission.READ_PHONE_STATE)) false else null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Page(title: String, back: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    val t = LocalText.current
    Scaffold(topBar = { TopAppBar(title = { Text(title, fontWeight = FontWeight.SemiBold) }, navigationIcon = { if (back != null) IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t["back"]) } }) }) { pad ->
        Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp, 4.dp, 16.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@SuppressLint("BatteryLife")
@Composable fun SetupScreen(rev: Int, done: () -> Unit) {
    val c = LocalContext.current; val app = c.app; val t = LocalText.current
    var look by remember { mutableIntStateOf(0) } // re-read permissions on return from system settings
    LifecycleResumeEffect(Unit) { look++; onPauseOrDispose { } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { look++; if (app.settings.get("setup", "") == "done") TrackerService.start(c, TrackerService.RESTART) }
    DisposableEffect(Unit) { val l = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ -> look++ }; rikka.shizuku.Shizuku.addRequestPermissionResultListener(l); onDispose { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(l) } }
    fun open(action: String, pkg: Boolean = true) { val i = Intent(action); runCatching { c.startActivity(if (pkg) i.setData(Uri.parse("package:${c.packageName}")) else i) }.onFailure { runCatching { c.startActivity(Intent(action)) } } }
    val usage = remember(look, rev) { app.collector.hasUsageAccess() }
    val shizuku = remember(look, rev) { ShizukuStats.state(c) }
    val fine = remember(look) { Setup.has(c, Manifest.permission.ACCESS_FINE_LOCATION) }

    Page(t["setupTitle"], null) {
        // Before anything else, for someone who cannot read the language the app starts in.
        OutlinedButton({ app.settings.set("lang", if (t.rtl) "en" else "ar") }) { Text(if (t.rtl) "English" else "العربية") }
        Item(t["pUsage"], t["pUsageWhy"], usage) { open(Sys.ACTION_USAGE_ACCESS_SETTINGS) }
        Item(t["pPhone"], t["pPhoneWhy"], remember(look) { Setup.has(c, Manifest.permission.READ_PHONE_STATE) }) { ask.launch(arrayOf(Manifest.permission.READ_PHONE_STATE)) }
        Item(t["pWifi"], if (fine && !remember(look) { Setup.locationOn(c) }) t["pLocationOff"] else t["pWifiWhy"], fine) { ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
        if (fine) Item(t["pWifiAll"], t["pWifiAllWhy"], remember(look) { Setup.has(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) { ask.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) }
        if (Build.VERSION.SDK_INT >= 33) Item(t["pNotify"], t["pNotifyWhy"], remember(look) { Setup.notify(c) }) { ask.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
        Item(t["pBattery"], t["pBatteryWhy"], remember(look) { Setup.battery(c) }) { open(Sys.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) }
        Item(t["pShizuku"], t["s$shizuku"], shizuku == ShizukuStats.State.READY, t["optional"], if (shizuku == ShizukuStats.State.STOPPED) t["openApp"] else t["allow"], shizuku != ShizukuStats.State.MISSING) {
            if (shizuku == ShizukuStats.State.STOPPED) c.packageManager.getLaunchIntentForPackage(ShizukuStats.PACKAGE)?.let(c::startActivity) else ShizukuStats.request()
        }
        Button({ app.settings.set("setup", "done"); TrackerService.start(c, TrackerService.RESTART); done() }, Modifier.fillMaxWidth(), enabled = usage || shizuku == ShizukuStats.State.READY) { Text(t["start"]) }
    }
}

@Composable private fun Item(title: String, why: String, ok: Boolean, tag: String? = null, action: String = LocalText.current["allow"], enabled: Boolean = true, click: () -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (tag != null) Text(tag, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(why, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        if (ok) Icon(Icons.Default.CheckCircle, LocalText.current["granted"], tint = MaterialTheme.colorScheme.primary) else if (enabled) FilledTonalButton(click) { Text(action) }
    }
}

private fun qr(text: String): Bitmap {
    val m = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 2))
    return Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888).apply { for (y in 0 until m.height) for (x in 0 until m.width) setPixel(x, y, if (m[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()) }
}

@Composable fun LinkScreen(rev: Int, back: () -> Unit) {
    val app = LocalContext.current.app; val t = LocalText.current; val scope = rememberCoroutineScope()
    val synced by app.sync.lastSync.collectAsStateWithLifecycle()
    var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var typed by remember { mutableStateOf("") }; var leaving by remember { mutableStateOf(false) }
    // The other device may be the one that manages to connect, a little later.
    LaunchedEffect(synced) { if (msg == t["joined"]) msg = t["joinedNow"] }
    fun join(s: String) { val c = Household.parse(s); if (c == null) { msg = t["badCode"]; return }; busy = true; scope.launch { msg = t[if (app.sync.join(c) > 0) "joinedNow" else "joined"]; busy = false; typed = "" } }
    val scan = rememberLauncherForActivityResult(ScanContract()) { it.contents?.let(::join) }
    val h = remember(rev, synced, busy) { app.sync.household }
    Page(t["link"], back) {
        Text(t["linkHelp"], style = MaterialTheme.typography.bodyMedium)
        msg?.let { Panel { Text(it, fontWeight = FontWeight.SemiBold) } }
        Button({ scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setOrientationLocked(false).setPrompt(t["scanPrompt"])) }, Modifier.fillMaxWidth(), enabled = !busy) { Icon(Icons.Default.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text(t["scan"]) }
        Panel {
            val img = remember(h) { qr(h.pairingText(app.sync.hosts())).asImageBitmap() }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Image(img, "QR", Modifier.align(Alignment.CenterHorizontally).size(210.dp).clip(RoundedCornerShape(8.dp)).background(Color.White), filterQuality = FilterQuality.None) }
            Text(t["codeHelp"], Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { SelectionContainer { Text(h.code.chunked(20).joinToString("\n") { it.trimEnd('-') }, Modifier.fillMaxWidth().padding(vertical = 6.dp), fontFamily = FontFamily.Monospace, fontSize = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
            Text(t["codePrivate"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(typed, { typed = it }, Modifier.weight(1f), label = { Text(t["haveCode"]) }, singleLine = true)
            Spacer(Modifier.width(8.dp)); FilledTonalButton({ join(typed) }, enabled = !busy && typed.isNotBlank()) { Text(t["join"]) }
        }
        Panel {
            Text(t["linked"], fontWeight = FontWeight.SemiBold)
            val peers = remember(rev, synced) { app.store.peers().associateBy { it.id } }; val others = remember(rev, synced) { app.store.devices().filter { it.id != app.store.deviceId } }
            if (others.isEmpty()) Text(t["noneLinked"], color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (d in others) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Icon(kindIcon(d.kind), null); Column(Modifier.padding(start = 12.dp)) { Text(d.name); Text(peers[d.id]?.let { t.f("updated", t.ago(it.last)) } ?: t["never"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            if (others.isNotEmpty()) TextButton({ leaving = true }) { Text(t["leave"]) }
        }
    }
    if (leaving) AlertDialog({ leaving = false }, title = { Text(t["leave"]) }, text = { Text(t["leaveConfirm"]) }, confirmButton = { TextButton({ app.sync.leave(); leaving = false }) { Text(t["leave"]) } }, dismissButton = { TextButton({ leaving = false }) { Text(t["cancel"]) } })
}

@Composable fun SettingsScreen(rev: Int, back: () -> Unit, setup: () -> Unit) {
    val app = LocalContext.current.app; val t = LocalText.current; val s = app.settings
    val devices = remember(rev) { app.store.devices() }; var name by remember { mutableStateOf(devices.first { it.id == app.store.deviceId }.name) }
    fun leave() { val n = name.trim(); if (n.isNotEmpty() && n != devices.first { it.id == app.store.deviceId }.name) app.store.editDevice(app.store.deviceId) { it.copy(name = n) }; back() }
    androidx.activity.compose.BackHandler { leave() }
    Page(t["settings"], ::leave) {
        OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text(t["myName"]) }, singleLine = true)
        Pick(t["monthStart"], (1..31).map { "$it" to "$it" }, "${s.monthStart}") { s.set("monthStart", it) }
        Pick(t["weekStart"], listOf(6, 7, 1).map { "$it" to DayOfWeek.of(it).getDisplayName(TextStyle.FULL, t.locale) }, "${s.weekStart.value}") { s.set("weekStart", it) }
        Pick(t["units"], listOf("binary" to t["binary"], "decimal" to t["decimal"]), s.get("units", "binary")) { s.set("units", it) }
        Pick(t["language"], listOf("ar" to "العربية", "en" to "English"), s.lang) { s.set("lang", it) }
        Pick(t["theme"], listOf("system" to t["system"], "light" to t["light"], "dark" to t["dark"]), s.theme) { s.set("theme", it) }
        Column { Check(t["shareApps"], s.shareApps) { s.set("shareApps", if (it) "1" else "0") }; Text(t["shareAppsHelp"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        for (d in devices.filter { it.hidden }) OutlinedButton({ app.store.editDevice(d.id) { it.copy(hidden = false) } }, Modifier.fillMaxWidth()) { Text("${t["show"]} ${d.name}") }
        val c = LocalContext.current; var refused by remember { mutableStateOf(false) }
        Panel {
            Text(t["addWidget"], fontWeight = FontWeight.SemiBold)
            for ((label, w) in listOf("wSmall" to SmallWidget::class.java, "wMedium" to MediumWidget::class.java, "wLarge" to LargeWidget::class.java))
                OutlinedButton({ refused = !Widgets.pin(c, w) }, Modifier.fillMaxWidth().padding(top = 6.dp)) { Text(t[label]) }
            if (refused) Text(t["wRefused"], Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall)
        }
        FilledTonalButton(setup, Modifier.fillMaxWidth()) { Text(t["permissions"]) }
    }
}
