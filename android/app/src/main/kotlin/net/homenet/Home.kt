package net.homenet

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.homenet.core.*
import java.time.*
import kotlin.math.*

/** Two tabs: what this device used, and what every linked device used on the home Wi-Fi. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun HomeScreen(rev: Int, open: (String) -> Unit) {
    val app = LocalContext.current.app; val t = LocalText.current; val s = app.settings; val scope = rememberCoroutineScope()
    val today = LocalDate.now(); val zone = ZoneId.systemDefault(); val me = app.store.deviceId
    var home by rememberSaveable { mutableStateOf(false) }
    var kind by rememberSaveable { mutableStateOf(PeriodKind.DAY) }
    var from by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }; var until by rememberSaveable { mutableLongStateOf(today.toEpochDay() + 1) }
    // Device tab
    var transport by rememberSaveable { mutableStateOf<String?>(null) }; var network by rememberSaveable { mutableStateOf<String?>(null) }
    // Home tab
    var everything by rememberSaveable { mutableStateOf(false) }; var device by rememberSaveable { mutableStateOf<String?>(null) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) } // an app
    var allApps by rememberSaveable { mutableStateOf(false) }; var table by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }; var picking by remember { mutableStateOf(false) }; var choosingHome by remember { mutableStateOf(false) }
    val range = DayRange(LocalDate.ofEpochDay(from), LocalDate.ofEpochDay(until))
    fun go(r: DayRange) { from = r.start.toEpochDay(); until = r.end.toEpochDay() }

    val homeNet by produceState<String?>(null, rev) { value = withContext(Dispatchers.Default) { Report.homeWifi(app.store, today, zone) } }
    val base = if (home) Filter(network = homeNet?.takeIf { !everything }) else Filter(me, transport)
    val view = if (home) base.copy(device = device, app = picked) else base.copy(network = network, app = picked)
    // The wider report lists what can be chosen; the narrower one is what is shown.
    val reports by produceState<Pair<Report, Report>?>(null, rev, range, base, view) { value = withContext(Dispatchers.Default) { Report.build(app.store, range, zone, base).let { it to if (view == base) it else Report.build(app.store, range, zone, view) } } }
    val importing by app.collector.importing.collectAsStateWithLifecycle(); val error by app.collector.error.collectAsStateWithLifecycle(); val shizukuFailed by app.collector.shizukuFailed.collectAsStateWithLifecycle()
    val devices = remember(rev) { app.store.devices().associateBy { it.id } }; val nets = remember(rev) { app.store.networks().associateBy { it.key } }; val prefs = remember(rev) { app.store.prefs().associateBy { it.key } }
    fun netName(k: String) = t.name(Share(k, Report.nameOf(k, nets, prefs), "", Bytes()))
    androidx.activity.compose.BackHandler(picked != null || network != null || device != null || transport != null) { if (picked != null) picked = null else if (network != null || device != null) { network = null; device = null } else transport = null }

    Scaffold(topBar = {
        TopAppBar(title = { Text(t["app"], fontWeight = FontWeight.SemiBold) }, actions = {
            IconButton({ scope.launch(Dispatchers.Default) { app.collector.refresh(full = true); app.sync.kick() } }) { Icon(Icons.Default.Refresh, t["refresh"]) }
            IconButton({ open("link") }) { Icon(Icons.Default.Devices, t["link"]) }
            IconButton({ open("settings") }) { Icon(Icons.Default.Settings, t["settings"]) }
        })
    }, bottomBar = {
        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            NavigationBarItem(!home, { home = false; picked = null }, { Icon(Icons.Default.Smartphone, null) }, label = { Text(t["tabDevice"]) })
            NavigationBarItem(home, { home = true; picked = null }, { Icon(Icons.Default.Home, null) }, label = { Text(t["tabHome"]) })
        }
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    PeriodKind.entries.forEachIndexed { i, k ->
                        SegmentedButton(kind == k, {
                            // Stay on the days being looked at, but never open on an empty future.
                            val anchor = minOf(range.end.minusDays(1), today); kind = k
                            if (k == PeriodKind.CUSTOM) { go(DayRange(range.start, anchor.plusDays(1))); picking = true } else go(s.range(k, anchor))
                        }, SegmentedButtonDefaults.itemShape(i, 4), icon = {}) { Text(t[k.name.lowercase()]) }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ go(Periods.shift(range, kind, -1, s.weekStart, s.monthStart)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, t["prev"]) }
                    Text(t.range(range, kind), Modifier.weight(1f).then(if (kind == PeriodKind.CUSTOM) Modifier.clickable { picking = true } else Modifier), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                    IconButton({ go(Periods.shift(range, kind, 1, s.weekStart, s.monthStart)) }, enabled = range.end <= today) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, t["next"]) }
                }
            }
            val missing = Setup.missing(app)
            if (missing != null) item { Notice(t[if (missing) "needUsage" else "needMore"], t["fix"]) { open("setup") } }
            else if (ShizukuStats.state(app) == ShizukuStats.State.NEEDS_PERMISSION) item { Notice(t["needShizuku"], t["fix"]) { open("setup") } }
            else if (shizukuFailed) item { Notice(t["shizukuFailed"], t["fix"]) { open("setup") } }

            val wide = reports?.first
            if (!home) item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Chips(listOf(null to t["all"], Kinds.WIFI to t["wifi"], Kinds.MOBILE to t["mobile"]), transport) { transport = it; network = null }
                    if (transport != null && wide != null) {
                        // Keep the chosen one in the row even when this period has none of it.
                        val keys = (wide.networks.map { it.id } + listOfNotNull(network)).distinct()
                        Chips(listOf(null to t[if (transport == Kinds.WIFI) "allWifi" else "allSims"]) + keys.map { it to netName(it) }, network) { network = it }
                    }
                }
            } else item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Chips(listOf("home" to (homeNet?.let(::netName) ?: t["homeWifi"]), "all" to t["everything"]), if (everything) "all" else "home") { everything = it == "all"; device = null } }
                    if (!everything) TextButton({ choosingHome = true }) { Text(t["changeHome"]) }
                }
            }
            if (home && !everything && homeNet == null) item { Text(t["noHome"], color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val appName = picked?.let { id -> t.app(AppShare(id, app.store.appNames().firstOrNull { it.app == id }?.name ?: id.substringAfter(':'), emptyList(), Bytes())) }
            val what = appName ?: if (home) device?.let { devices[it]?.name } else network?.let(::netName)
            if (what != null) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (picked != null) AppIcon(picked!!, Modifier.padding(end = 10.dp).size(28.dp))
                    Text(what, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (picked == null) TextButton({ editing = device.takeIf { home } ?: network }) { Text(t["edit"]) }
                    TextButton({ if (picked != null) picked = null else { device = null; network = null } }) { Text(t["showAll"]) }
                }
            }
            item {
                val rep = reports?.second ?: return@item Spacer(Modifier.height(340.dp))
                Panel {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text(what ?: if (home) t["household"] else t[transport ?: "thisDevice"], style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.Bottom) {
                                val (n, u) = t.split(rep.total.total)
                                Text(n, fontSize = 52.sp, lineHeight = 60.sp, fontWeight = FontWeight.SemiBold)
                                Text(u, Modifier.padding(start = 8.dp, bottom = 10.dp), fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("${t["download"]} ${t.size(rep.total.rx)}   ·   ${t["upload"]} ${t.size(rep.total.tx)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (rep.series.size > 1) TextButton({ table = !table }) { Text(t[if (table) "chart" else "table"]) }
                    }
                    val note = if (rep.total.total == 0L) t["empty"] else if (rep.hotspotSkipped.total > 0) t.f("hotspotSkipped", t.size(rep.hotspotSkipped.total)) else null
                    if (note != null) Text(note, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // An app's single day has no hours to draw.
                    if (rep.series.size > 1) { Spacer(Modifier.height(16.dp)); if (table) UsageTable(rep) else UsageChart(rep, Modifier.fillMaxWidth().height(200.dp)) }
                }
            }
            reports?.second?.let { rep ->
                if (home && device == null || picked != null && rep.devices.size > 1) item { ShareList(t["devices"], rep.devices) { if (home) device = it } }
                if (home && !everything) item { Text(t["onlyLinked"], Modifier.clickable { open("link") }.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (picked == null) item { AppList(rep.apps, home && device == null, devices, allApps, { allApps = !allApps }) { picked = it } }
                if (network == null && (!home || everything || picked != null) && rep.networks.size > 1) item { ShareList(t["networks"], rep.networks) { if (!home) { transport = nets[it]?.kind?.takeIf { k -> k == Kinds.WIFI || k == Kinds.MOBILE }; network = it } } }
            }
            item {
                val line = if (importing) t["importing"] else error?.let { t.f("readError", it) } ?: app.collector.lastRead.takeIf { it > 0 }?.let { t.f("updated", t.ago(it)) }
                if (line != null) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (picking) RangeDialog(range, { picking = false }) { go(it); picking = false }
    editing?.let { if (home) EditDevice(it) { editing = null } else EditNetwork(it) { editing = null } }
    if (choosingHome) AlertDialog({ choosingHome = false }, title = { Text(t["homeWifi"]) }, confirmButton = { TextButton({ choosingHome = false }) { Text(t["cancel"]) } }, text = {
        LazyColumn { items(nets.values.filter { it.key.startsWith("wifi:") && prefs[it.key]?.into.isNullOrEmpty() }.sortedBy { netName(it.key) }) { n ->
            Row(Modifier.fillMaxWidth().clickable { app.store.setPref(Pref("home", into = n.key, at = 0)); choosingHome = false }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(n.key == homeNet, null, Modifier.padding(end = 10.dp)); Text(netName(n.key)) }
        } }
    })
}

@Composable private fun Chips(options: List<Pair<String?, String>>, value: String?, set: (String?) -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((k, v) in options) FilterChip(k == value, { set(k) }, { Text(v, maxLines = 1) })
    }

/** The real icon when the app is installed here, otherwise the kind of device it runs on. */
@Composable fun AppIcon(id: String, modifier: Modifier) {
    val pm = LocalContext.current.packageManager
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, id) { value = withContext(Dispatchers.IO) { id.removePrefix("android:").takeIf { it != id }?.let { p -> runCatching { pm.getApplicationIcon(p).toBitmap(96, 96).asImageBitmap() }.getOrNull() } } }
    img?.let { Image(it, null, modifier) } ?: Icon(if (id.isEmpty()) Icons.Default.QuestionMark else if (id == "android:tethering") Icons.Default.WifiTethering else if (id.startsWith("win:")) Icons.Default.Laptop else Icons.Default.Android, null, modifier.padding(4.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun AppList(apps: List<AppShare>, showDevices: Boolean, devices: Map<String, Device>, all: Boolean, more: () -> Unit, pick: (String) -> Unit) = Panel {
    val t = LocalText.current; val c = LocalChart.current; val top = apps.filter { it.id.isNotEmpty() }.maxOfOrNull { it.bytes.total } ?: 1 // not the unidentified rest
    Text(t["topApps"], style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    if (apps.isEmpty()) Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (a in if (all) apps else apps.take(6)) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(a.id.isNotEmpty()) { pick(a.id) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(a.id, Modifier.size(34.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row { Text(t.app(a), Modifier.weight(1f).padding(end = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(t.size(a.bytes.total), fontWeight = FontWeight.SemiBold) }
            if (showDevices && a.devices.isNotEmpty()) Text(a.devices.mapNotNull { devices[it]?.name }.joinToString("، ".takeIf { t.rtl } ?: ", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(c.track)) { Box(Modifier.fillMaxWidth((a.bytes.total.toFloat() / top).coerceIn(.012f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(c.bar)) }
        }
    }
    if (apps.size > 6) TextButton(more, Modifier.align(Alignment.CenterHorizontally)) { Text(if (all) t["lessApps"] else t.f("allApps", apps.size)) }
}

@Composable fun Panel(content: @Composable ColumnScope.() -> Unit) =
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp, 14.dp), content = content) }

@Composable fun Notice(text: String, action: String, onClick: () -> Unit) =
    Surface(onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(action, Modifier.padding(start = 12.dp), fontWeight = FontWeight.SemiBold) }
    }

fun kindIcon(kind: String): ImageVector = when (kind) { Kinds.WIFI -> Icons.Default.Wifi; Kinds.MOBILE -> Icons.Default.SimCard; Kinds.ETHERNET -> Icons.Default.SettingsEthernet; "windows" -> Icons.Default.Laptop; "android" -> Icons.Default.Smartphone; else -> Icons.Default.Public }

@Composable private fun ShareList(title: String, items: List<Share>, pick: (String) -> Unit) = Panel {
    val t = LocalText.current; val c = LocalChart.current
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    if (items.isEmpty()) Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (x in items) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { pick(x.id) }.padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(kindIcon(x.kind), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(t.name(x), Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.size(x.bytes.total), fontWeight = FontWeight.SemiBold)
        }
        val share = x.bytes.total.toFloat() / max(1L, items[0].bytes.total)
        Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.track)) { Box(Modifier.fillMaxWidth(max(.012f, share)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(c.bar)) }
    }
}

@Composable private fun UsageTable(r: Report) {
    val t = LocalText.current
    @Composable fun line(cells: List<String>, head: Boolean) = Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        cells.forEachIndexed { i, s -> Text(s, Modifier.weight(if (i == 0) 1.5f else 1f), style = if (head) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall, color = if (head) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface) }
    }
    line(listOf("", t["download"], t["upload"], t["total"]), true)
    for (p in r.series.reversed()) if (p.bytes.total > 0) { HorizontalDivider(color = LocalChart.current.grid); line(listOf(t.point(p.start, r.step), t.size(p.bytes.rx), t.size(p.bytes.tx), t.size(p.bytes.total)), false) }
}

/** A round step in the unit shown, so ticks read 0 / 2 / 4 GB. */
internal fun niceStep(max: Double, k: Double): Double {
    var unit = 1.0; while (max / unit >= k) unit *= k
    val raw = max / unit / 4; val mag = 10.0.pow(floor(log10(raw)))
    return listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * mag >= raw - 1e-9 } * mag * unit
}

@Composable fun UsageChart(r: Report, modifier: Modifier) {
    val t = LocalText.current; val c = LocalChart.current; val m = rememberTextMeasurer(); val n = r.series.size
    var picked by remember(r) { mutableStateOf<Int?>(null) }
    val label = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textDirection = if (t.rtl) TextDirection.Rtl else TextDirection.Ltr)
    val wash = MaterialTheme.colorScheme.onSurface.copy(alpha = .07f)
    val p = picked?.let { r.series.getOrNull(it) }
    // Always one line high, so tapping does not move the chart.
    Text(p?.let { "${t.point(it.start, r.step)}  ·  ${t.size(it.bytes.total)}  (${t["download"]} ${t.size(it.bytes.rx)})" } ?: "", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Canvas(modifier.semantics { contentDescription = "${t["chart"]} ${t.size(r.total.total)}" }.pointerInput(r, t.rtl) {
        detectTapGestures { o ->
            val axis = 58.dp.toPx(); val x = if (t.rtl) o.x else o.x - axis; val i = floor(x / ((size.width - axis) / n)).toInt()
            val k = if (t.rtl) n - 1 - i else i
            picked = if (k in 0 until n && k != picked) k else null
        }
    }) {
        val axis = 58.dp.toPx(); val left = if (t.rtl) 0f else axis; val plot = size.width - axis; val bottom = size.height - 22.dp.toPx(); val top = 8.dp.toPx()
        val slot = plot / n; fun x(i: Int) = left + (if (t.rtl) n - 1 - i else i) * slot
        val max = r.series.maxOf { it.bytes.total }.toDouble().coerceAtLeast(1024.0 * 1024)
        val step = niceStep(max, if (t.decimal) 1000.0 else 1024.0); val ceil = ceil(max / step - 1e-9) * step
        fun y(v: Double) = (bottom - v / ceil * (bottom - top)).toFloat()
        var v = 0.0
        while (v <= ceil + step / 2) {
            drawLine(if (v == 0.0) c.axis else c.grid, Offset(left, y(v)), Offset(left + plot, y(v)), 1.dp.toPx())
            val l = m.measure(if (v == 0.0) "0" else t.size(v.toLong()), label)
            drawText(l, topLeft = Offset(if (t.rtl) plot + 8.dp.toPx() else axis - 8.dp.toPx() - l.size.width, y(v) - l.size.height / 2f)); v += step
        }
        val w = min(24.dp.toPx(), slot - max(2.dp.toPx(), slot * .3f)).coerceAtLeast(1.dp.toPx())
        picked?.let { drawRect(wash, Offset(x(it), top), Size(slot, bottom - top)) }
        r.series.forEachIndexed { i, s ->
            if (s.bytes.total > 0) {
                val yy = min(y(s.bytes.total.toDouble()), bottom - 1.dp.toPx()); val rad = CornerRadius(min(4.dp.toPx(), min(w / 2, bottom - yy))); val a = x(i) + (slot - w) / 2
                drawPath(Path().apply { addRoundRect(RoundRect(a, yy, a + w, bottom, topLeftCornerRadius = rad, topRightCornerRadius = rad)) }, c.bar)
            }
        }
        val oneMonth = r.series.first().start.month == r.series.last().start.month
        fun short(i: Int) = r.series[i].start.let { d -> when (r.step) { Step.HOUR -> "%02d".format(java.util.Locale.ROOT, d.hour); Step.DAY -> t.date(d.toLocalDate(), if (n <= 7) "EEE" else if (oneMonth) "d" else "d MMM"); Step.MONTH -> t.date(d.toLocalDate(), "MMM") } }
        val widest = (0 until n).maxOf { m.measure(short(it), label).size.width } + 8.dp.toPx()
        var every = max(1, ceil(widest / slot).toInt()); if (r.step == Step.HOUR) every = listOf(1, 2, 3, 4, 6, 12, 24).first { it >= min(24, every) }
        for (i in 0 until n step every) { val l = m.measure(short(i), label); val half = l.size.width / 2f; drawText(l, topLeft = Offset((x(i) + slot / 2).coerceIn(half, size.width - half) - half, bottom + 5.dp.toPx())) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun RangeDialog(r: DayRange, close: () -> Unit, pick: (DayRange) -> Unit) {
    val t = LocalText.current; fun ms(d: LocalDate) = d.toEpochDay() * 86_400_000
    val state = rememberDateRangePickerState(ms(r.start), ms(r.end.minusDays(1)), selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= ms(LocalDate.now()) })
    DatePickerDialog(close, { TextButton({ val a = state.selectedStartDateMillis!! / 86_400_000; val b = (state.selectedEndDateMillis ?: state.selectedStartDateMillis!!) / 86_400_000; pick(DayRange(LocalDate.ofEpochDay(a), LocalDate.ofEpochDay(b + 1))) }, enabled = state.selectedStartDateMillis != null) { Text(t["show"]) } }, dismissButton = { TextButton(close) { Text(t["cancel"]) } }) {
        DateRangePicker(state, Modifier.height(480.dp), title = {}, showModeToggle = false)
    }
}

@Composable private fun EditDevice(id: String, close: () -> Unit) {
    val app = LocalContext.current.app; val t = LocalText.current; val d = remember { app.store.devices().first { it.id == id } }
    var name by remember { mutableStateOf(d.name) }; var hidden by remember { mutableStateOf(d.hidden) }
    AlertDialog(close, title = { Text(t["edit"]) }, text = { Column {
        OutlinedTextField(name, { name = it.take(60) }, label = { Text(t["name"]) }, singleLine = true)
        if (id != app.store.deviceId) Check(t["hideDevice"], hidden) { hidden = it }
    } }, confirmButton = { TextButton({ app.store.editDevice(id) { it.copy(name = name.trim().ifEmpty { it.name }, hidden = hidden) }; close() }) { Text(t["save"]) } }, dismissButton = { TextButton(close) { Text(t["cancel"]) } })
}

@Composable private fun EditNetwork(key: String, close: () -> Unit) {
    val app = LocalContext.current.app; val t = LocalText.current
    val nets = remember { app.store.networks().associateBy { it.key } }; val prefs = remember { app.store.prefs().associateBy { it.key } }; val old = prefs[key]
    var name by remember { mutableStateOf(Report.nameOf(key, nets, prefs)) }; var into by remember { mutableStateOf(old?.into ?: "") }; var hot by remember { mutableStateOf(old?.hotspot ?: "") }
    AlertDialog(close, title = { Text(t["edit"]) }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        OutlinedTextField(name, { name = it.take(60) }, label = { Text(t["name"]) }, singleLine = true)
        Pick(t["mergeInto"], listOf("" to t["noMerge"]) + nets.values.filter { it.key != key && it.kind != Kinds.VIRTUAL && prefs[it.key]?.into.isNullOrEmpty() }.map { it.key to t.name(Share(it.key, Report.nameOf(it.key, nets, prefs), it.kind, Bytes())) }, into) { into = it }
        if (nets[key]?.kind == Kinds.WIFI) { Pick(t["hotspotOf"], listOf("" to t["noHotspot"]) + app.store.devices().filter { it.kind == "android" }.map { it.id to it.name }, hot) { hot = it }; Text(t["hotspotHelp"], Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall) }
    } }, confirmButton = { TextButton({ app.store.setPref(Pref(key, name.trim().takeIf { it.isNotEmpty() && it != nets[key]?.name }, into.ifEmpty { null }, hot.ifEmpty { null }, 0)); close() }) { Text(t["save"]) } }, dismissButton = { TextButton(close) { Text(t["cancel"]) } })
}

@Composable fun Check(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { set(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(on, null, Modifier.padding(end = 10.dp)); Text(label) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Pick(label: String, options: List<Pair<String, String>>, value: String, set: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }, Modifier.padding(top = 10.dp)) {
        OutlinedTextField((options.firstOrNull { it.first == value } ?: options[0]).second, {}, Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(), readOnly = true, singleLine = true, label = { Text(label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) })
        ExposedDropdownMenu(open, { open = false }) { for ((k, v) in options) DropdownMenuItem({ Text(v) }, { set(k); open = false }) }
    }
}
