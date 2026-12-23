package app.zoyi.scope.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

object Ink {
    val background = Color(0xFF0B1220)
    val panel = Color(0xFF131C2E)
    val plot = Color(0xFF060B14)
    val grid = Color(0xFF1E2A40)
    val axis = Color(0xFF3A4A66)
    val text = Color(0xFFE2E8F0)
    val dim = Color(0xFF94A3B8)
    val channels = listOf(Color(0xFFFACC15), Color(0xFF38BDF8))
    val time = Color(0xFFA78BFA)
    val level = Color(0xFF34D399)
    val trigger = Color(0xFFFB923C)
    val good = Color(0xFF4ADE80)
    val bad = Color(0xFFF87171)
    fun channel(n: Int) = channels[(n - 1).coerceIn(0, 1)]
}

@Composable
fun ZoyiTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Color(0xFF60A5FA), onPrimary = Color(0xFF04101F), secondaryContainer = Color(0xFF1E3A5F), onSecondaryContainer = Ink.text,
        background = Ink.background, onBackground = Ink.text, surface = Ink.background, onSurface = Ink.text,
        surfaceVariant = Ink.panel, onSurfaceVariant = Ink.dim, surfaceContainer = Ink.panel, surfaceContainerHigh = Ink.panel,
        outline = Ink.axis, error = Ink.bad,
    ),
    // The Material text is loose; these pages are dense with numbers.
    content = { CompositionLocalProvider(LocalTextStyle provides TextStyle(color = Ink.text, fontSize = 16.sp), content = content) },
)
