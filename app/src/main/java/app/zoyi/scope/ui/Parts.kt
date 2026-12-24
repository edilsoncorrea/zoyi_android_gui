package app.zoyi.scope.ui

import app.zoyi.scope.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoyi.scope.core.parseSi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A button with an on state. */
@Composable
fun Key(text: String, modifier: Modifier = Modifier, on: Boolean = false, color: Color = MaterialTheme.colorScheme.primary, enabled: Boolean = true, pad: Dp = 10.dp, onClick: () -> Unit) {
    Box(
        modifier.alpha(if (enabled) 1f else 0.4f).heightIn(min = 42.dp).clip(RoundedCornerShape(9.dp)).background(if (on) color.copy(alpha = 0.9f) else Ink.panel)
            .border(1.dp, if (on) color else Ink.grid, RoundedCornerShape(9.dp))
            .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = pad),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) Color(0xFF04101F) else Ink.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** One choice among a few. */
@Composable
fun <T> Choice(options: List<Pair<T, String>>, value: T?, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, enabled: Boolean = true, onPick: (T) -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((v, text) in options) Key(text, Modifier.weight(1f), v == value, color, enabled) { onPick(v) }
    }
}

/** − value +. Holding repeats. */
@Composable
fun Stepper(label: String, value: String, modifier: Modifier = Modifier, color: Color = Ink.text, enabled: Boolean = true, onValue: (() -> Unit)? = null, step: (Int) -> Unit) {
    Row(modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(9.dp)).background(Ink.panel).alpha(if (enabled) 1f else 0.4f), verticalAlignment = Alignment.CenterVertically) {
        Repeat("−", tr(R.string.decrease, label), enabled) { step(-1) }
        Column(Modifier.weight(1f).then(if (onValue != null) Modifier.clickable(enabled, onClick = onValue) else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Ink.dim, fontSize = 11.sp, maxLines = 1)
            Text(value, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, textAlign = TextAlign.Center)
        }
        Repeat("+", tr(R.string.increase, label), enabled) { step(1) }
    }
}

@Composable
fun Repeat(text: String, description: String, enabled: Boolean = true, width: Dp = 40.dp, act: () -> Unit) {
    val now by rememberUpdatedState(act)
    Box(
        Modifier.size(width, 46.dp).semantics { contentDescription = description; role = Role.Button; onClick { now(); true } }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                coroutineScope {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        now()
                        val job = launch { delay(450); while (true) { now(); delay(90) } }
                        waitForUpOrCancellation()
                        job.cancel()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 22.sp, color = Ink.text) }
}

/** A drop-down list. */
@Composable
fun <T> Pick(label: String, options: List<Pair<T, String>>, value: T?, modifier: Modifier = Modifier, enabled: Boolean = true, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(9.dp)).background(Ink.panel).alpha(if (enabled) 1f else 0.4f)
                .clickable(enabled, role = Role.DropdownList) { open = true }.padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
            Text(label, color = Ink.dim, fontSize = 11.sp)
            Text((options.firstOrNull { it.first == value }?.second ?: "--") + "  ▾", fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // A long list would end under the navigation bar; this one scrolls instead.
        val most = LocalConfiguration.current.screenHeightDp.dp * 0.6f
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = most)) { for ((v, text) in options) DropdownMenuItem({ Text(text) }, { open = false; onPick(v) }) }
    }
}

/** Asks for a number with a unit prefix: 20m, 1.5k. */
@Composable
fun NumberDialog(title: String, start: String, unit: String, onDismiss: () -> Unit, onValue: (Double) -> Unit) {
    var text by remember { mutableStateOf(start) }
    val value = parseSi(text)
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true, suffix = { Text(unit) }, isError = value == null,
                supportingText = { Text(tr(R.string.number_hint)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
        },
        confirmButton = { TextButton({ value?.let(onValue); onDismiss() }, enabled = value != null) { Text(tr(R.string.apply)) } },
        dismissButton = { TextButton(onDismiss) { Text(tr(R.string.cancel)) } },
    )
}

@Composable
fun Title(text: String, color: Color = Ink.dim) = Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))

@Composable
fun SwitchRow(text: String, on: Boolean, detail: String? = null, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.Switch) { change(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, fontSize = 15.sp)
            if (detail != null) Text(detail, color = Ink.dim, fontSize = 12.sp)
        }
        Switch(on, null, enabled = enabled)
    }
}
