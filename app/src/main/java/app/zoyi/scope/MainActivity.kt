package app.zoyi.scope

import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zoyi.scope.core.PowerSource
import app.zoyi.scope.ui.*

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(0), androidx.activity.SystemBarStyle.dark(0))
        setContent { ZoyiTheme { App(vm) { on -> if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } } }
    }

    // In the background the link stays, without acquiring. A multimeter log goes on.
    override fun onStart() { super.onStart(); vm.meter.paused = false }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) vm.meter.paused = !vm.logging.value }
}

private enum class Page(val title: Int, val mode: String?) { Scope(R.string.page_scope, "SCOP"), Dmm(R.string.page_dmm, "DMM"), Gen(R.string.page_gen, "GEN"), Decoder(R.string.page_decoder, "SCOP"), Settings(R.string.page_settings, null), Console(R.string.page_console, null) }

@Composable
private fun App(vm: MainViewModel, keepScreenOn: (Boolean) -> Unit) {
    val state by vm.link.collectAsStateWithLifecycle()
    val mode by vm.meter.mode.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val target by vm.target.collectAsStateWithLifecycle()
    val battery by vm.meter.battery.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var page by rememberSaveable { mutableStateOf(Page.Scope) }
    val connected = state == LinkState.On && mode.isNotEmpty()

    LaunchedEffect(state) { keepScreenOn(state == LinkState.On) }
    // A connection opens on the page of the meter's mode, not on the console of the last one.
    LaunchedEffect(connected) { if (connected && page.mode == null) page = Page.entries.first { it.mode == mode } }
    // Lying down there is little height: the wave takes the place of the status bar.
    val view = LocalView.current
    val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE && connected
    LaunchedEffect(wide) {
        val bars = WindowCompat.getInsetsController((view.context as ComponentActivity).window, view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (wide) bars.hide(WindowInsetsCompat.Type.statusBars()) else bars.show(WindowInsetsCompat.Type.statusBars())
    }
    LaunchedEffect(notice) { notice?.let { snack.showSnackbar(it.on(view.context)); vm.notice.value = null } }
    // The mode may be changed on the meter itself: the page follows.
    LaunchedEffect(mode) {
        if (mode.isNotEmpty() && page.mode != null && page.mode != mode) page = Page.entries.first { it.mode == mode }
    }
    BackHandler(connected && page != Page.Scope) { page = Page.Scope; vm.meter.selectMode("SCOP") }

    Scaffold(containerColor = Ink.background, snackbarHost = { SnackbarHost(snack) }, topBar = {
        if (connected) Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            battery?.let { b -> Key(if (b.source == PowerSource.Charging) "⚡ ${b.percent} %" else tr(R.string.battery_short, b.percent), on = b.low, color = Ink.bad) { page = Page.Settings } }
            for (p in Page.entries) Key(tr(p.title), on = p == page) { page = p; if (p.mode != null && p.mode != mode) vm.meter.selectMode(p.mode) }
            Key(tr(R.string.disconnect, target?.name.orEmpty())) { vm.disconnect() }
        }
    }) { inner ->
        Box(Modifier.fillMaxSize().padding(inner).consumeWindowInsets(inner).imePadding()) {
            if (!connected) ConnectScreen(vm) else when (page) {
                Page.Scope -> ScopeScreen(vm)
                Page.Dmm -> DmmScreen(vm)
                Page.Gen -> GenScreen(vm)
                Page.Decoder -> DecoderScreen(vm) { page = Page.Scope }
                Page.Settings -> SettingsScreen(vm)
                Page.Console -> ConsoleScreen(vm)
            }
        }
    }
}
