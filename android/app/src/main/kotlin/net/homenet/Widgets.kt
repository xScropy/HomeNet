package net.homenet

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.color.ColorProvider
import androidx.glance.layout.*
import androidx.glance.text.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.homenet.core.*

private val ink = ColorProvider(Color(0xFF191919), Color(0xFFEFEFEF)); private val quiet = ColorProvider(Color(0xFF666666), Color(0xFFA8A8A8))
private val card = ColorProvider(Color.White, Color(0xFF191919)); private val bar = ColorProvider(Color(0xFF257DE0), Color(0xFF338CED)); private val track = ColorProvider(Color(0xFFE9E9E9), Color(0xFF333333))

enum class WidgetSize { SMALL, MEDIUM, LARGE }

private data class Data(val t: net.homenet.Text, val day: Report, val week: Report, val month: Report, val shared: Boolean)

/** Home screen widgets. They show the household once a second device is linked. */
class UsageWidget(private val kind: WidgetSize) : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app
        suspend fun load() = withContext(Dispatchers.Default) { Data(app.settings.text, app.report(PeriodKind.DAY), app.report(PeriodKind.WEEK), app.report(PeriodKind.MONTH), app.store.devices().count { !it.hidden } > 1) }
        val first = load()
        provideContent {
            // Android keeps this running for a while after an update, and a second update does not start it again:
            // follow the data from in here, or the widget would stay on the older figures.
            val rev by app.changes.collectAsState()
            val data by produceState(first, rev) { value = load() }
            val (t, day, week, month, shared) = data
            // The launcher lays widgets out in the phone's direction, which need not be the app's.
            val end = if (t.rtl) TextAlign.Right else TextAlign.Left
            val flip = t.rtl != (LocalContext.current.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL)
            // Without the mark, "6.1 ج.ب" on an English phone puts the unit before the number.
            fun size(b: Bytes) = (if (t.rtl) "\u200F" else "") + t.size(b.total)
            Column(GlanceModifier.fillMaxSize().background(card).cornerRadius(20.dp).padding(16.dp, 12.dp).clickable(actionStartActivity<MainActivity>())) {
                Text(if (shared && kind != WidgetSize.SMALL) "${t["household"]} · ${t["today"]}" else t["today"], GlanceModifier.fillMaxWidth(), TextStyle(quiet, 12.sp, textAlign = end), 1)
                Text(size(day.total), GlanceModifier.fillMaxWidth(), TextStyle(ink, if (kind == WidgetSize.SMALL) 24.sp else 30.sp, FontWeight.Bold, textAlign = end), 1)
                if (kind != WidgetSize.SMALL) {
                    Spacer(GlanceModifier.height(6.dp))
                    val pair = listOf(t["thisWeek"] to week, t["thisMonth"] to month)
                    Row(GlanceModifier.fillMaxWidth()) { for ((l, r) in if (flip) pair.reversed() else pair) Column(GlanceModifier.defaultWeight()) { Text(l, GlanceModifier.fillMaxWidth(), TextStyle(quiet, 11.sp, textAlign = end), 1); Text(size(r.total), GlanceModifier.fillMaxWidth(), TextStyle(ink, 15.sp, FontWeight.Medium, textAlign = end), 1) } }
                }
                if (kind == WidgetSize.LARGE) {
                    // A list, because a widget column drops everything after its tenth child, and to fit any size.
                    val lines = listOf(day.networks.take(3), if (shared) day.devices.take(3) else emptyList()).flatMap { l -> l.map { it to it.bytes.total.toFloat() / maxOf(1, l[0].bytes.total) } }
                    LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight().padding(top = 4.dp)) { items(lines) { (x, share) -> Line(t.name(x), size(x.bytes), share, end, flip) } }
                }
            }
        }
    }

    @Composable private fun Line(name: String, size: String, share: Float, align: TextAlign, flip: Boolean) = Column(GlanceModifier.fillMaxWidth().padding(top = 6.dp).clickable(actionStartActivity<MainActivity>())) {
        Row(GlanceModifier.fillMaxWidth()) {
            val n = @Composable { m: GlanceModifier -> Text(name, m, TextStyle(ink, 12.sp, textAlign = align), 1) }
            val s = @Composable { Text(size, style = TextStyle(ink, 12.sp, FontWeight.Medium), maxLines = 1) }
            if (flip) { s(); n(GlanceModifier.defaultWeight()) } else { n(GlanceModifier.defaultWeight()); s() }
        }
        // The bar always fills from the phone's side; to fill from the other, draw the empty part instead.
        val part = share.coerceIn(.012f, 1f)
        if (flip) LinearProgressIndicator(1 - part, GlanceModifier.fillMaxWidth().height(4.dp), track, bar) else LinearProgressIndicator(part, GlanceModifier.fillMaxWidth().height(4.dp), bar, track)
    }
}

class SmallWidget : GlanceAppWidgetReceiver() { override val glanceAppWidget = UsageWidget(WidgetSize.SMALL) }
class MediumWidget : GlanceAppWidgetReceiver() { override val glanceAppWidget = UsageWidget(WidgetSize.MEDIUM) }
class LargeWidget : GlanceAppWidgetReceiver() { override val glanceAppWidget = UsageWidget(WidgetSize.LARGE) }

object Widgets {
    /** Asks the launcher to place a widget; the phone shows its own confirmation. */
    fun pin(c: Context, receiver: Class<out GlanceAppWidgetReceiver>) = android.appwidget.AppWidgetManager.getInstance(c).let { it.isRequestPinAppWidgetSupported && it.requestPinAppWidget(android.content.ComponentName(c, receiver), null, null) }
    suspend fun updateAll(c: Context) = runCatching {
        val m = GlanceAppWidgetManager(c)
        // All three share one class, so ask the system which widget each id is.
        for ((r, k) in listOf(SmallWidget::class.java to WidgetSize.SMALL, MediumWidget::class.java to WidgetSize.MEDIUM, LargeWidget::class.java to WidgetSize.LARGE))
            for (id in android.appwidget.AppWidgetManager.getInstance(c).getAppWidgetIds(android.content.ComponentName(c, r))) UsageWidget(k).update(c, m.getGlanceIdBy(id))
    }
}
