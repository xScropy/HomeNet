package net.homenet

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); enableEdgeToEdge(); setContent { Root() } }
    override fun onResume() {
        super.onResume()
        if (app.settings.get("setup", "") == "done") { TrackerService.start(this); lifecycleScope.launch(Dispatchers.Default) { app.collector.refresh(full = true) }; app.sync.kick() }
    }
}

val LocalText = staticCompositionLocalOf { Text(rtl = true, decimal = false) }
/** Chart colours: one series, so one blue, stepped for each surface. */
data class ChartColors(val bar: Color, val grid: Color, val axis: Color, val track: Color)
val LocalChart = staticCompositionLocalOf { ChartColors(Color(0xFF257DE0), Color(0xFFE7E7E7), Color(0xFFC2C2C2), Color(0x14000000)) }

@Composable fun Theme(text: Text, dark: Boolean, content: @Composable () -> Unit) {
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF6AABF1), onPrimary = Color(0xFF06264F), primaryContainer = Color(0xFF0F4A96), onPrimaryContainer = Color(0xFFCCE3FD), secondaryContainer = Color(0xFF17406F), onSecondaryContainer = Color(0xFFCCE3FD),
        background = Color(0xFF0B0B0B), surface = Color(0xFF0B0B0B), surfaceContainer = Color(0xFF191919), surfaceContainerHigh = Color(0xFF232323), surfaceContainerHighest = Color(0xFF2B2B2B), onSurface = Color(0xFFEFEFEF), onSurfaceVariant = Color(0xFFA8A8A8))
    else lightColorScheme(primary = Color(0xFF1B64BE), primaryContainer = Color(0xFFCCE3FD), onPrimaryContainer = Color(0xFF0E3D7E), secondaryContainer = Color(0xFFCCE3FD), onSecondaryContainer = Color(0xFF0E3D7E),
        background = Color(0xFFF6F6F6), surface = Color(0xFFF6F6F6), surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFEDEDED), onSurface = Color(0xFF191919), onSurfaceVariant = Color(0xFF666666))
    CompositionLocalProvider(
        LocalText provides text, LocalLayoutDirection provides if (text.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
        LocalChart provides if (dark) ChartColors(Color(0xFF338CED), Color(0xFF303030), Color(0xFF474747), Color(0x1FFFFFFF)) else ChartColors(Color(0xFF257DE0), Color(0xFFE7E7E7), Color(0xFFC2C2C2), Color(0x14000000)),
    ) { MaterialTheme(colorScheme = scheme, content = content) }
}

@Composable fun Root() {
    val app = LocalContext.current.app
    val rev by app.changes.collectAsStateWithLifecycle()
    val s = remember(rev) { app.settings }
    val dark = when (s.theme) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    val view = LocalContext.current as? ComponentActivity
    LaunchedEffect(dark) { view?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } } }
    var screen by rememberSaveable { mutableStateOf(if (s.get("setup", "") == "done") "home" else "setup") }
    Theme(s.text, dark) {
        BackHandler(screen != "home" && s.get("setup", "") == "done") { screen = "home" }
        when (screen) {
            "setup" -> SetupScreen(rev) { screen = "home" }
            "link" -> LinkScreen(rev) { screen = "home" }
            "settings" -> SettingsScreen(rev, { screen = "home" }) { screen = "setup" }
            else -> HomeScreen(rev) { screen = it }
        }
    }
}
