package app.zoyi.scope.ui

import app.zoyi.scope.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zoyi.scope.MainViewModel
import app.zoyi.scope.core.*

/** The meter's own settings and its battery. Each change goes to the meter at once. */
@Composable
fun SettingsScreen(vm: MainViewModel) {
    val list by vm.meter.device.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.meter.loadSettings() } // they may have changed on the meter
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BatteryCard(vm)
        val all = list
        when {
            all == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(tr(R.string.reading_settings), color = Ink.dim)
            }
            all.isEmpty() -> Text(tr(R.string.settings_unsupported), color = Ink.dim)
            else -> {
                for (group in SettingGroup.entries) {
                    // A setting with a single choice has nothing to change.
                    val shown = SettingInfo.all.filter { it.group == group }.mapNotNull { i -> all.firstOrNull { it.path == i.path } }.filter { it.isSwitch || it.info?.range != null || it.choices.size > 1 }
                    if (shown.isEmpty()) continue
                    Title(group.title.text())
                    for (s in shown) Setting(s) { vm.meter.setSetting(s.path, it) }
                }
                Text(tr(R.string.settings_saved_note), color = Ink.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun Setting(s: DeviceSetting, change: (String) -> Unit) {
    val info = s.info ?: return
    val range = info.range
    when {
        s.isSwitch -> SwitchRow(info.title.text(), s.value == "true", info.detail?.text()) { change("$it") }
        range != null -> {
            val now = s.value.toIntOrNull() ?: range.first
            Stepper(info.title.text(), s.label(s.value).text(), Modifier.fillMaxWidth()) { d ->
                val next = (now + d * range.step).coerceIn(range.first, range.last)
                if (next != now) change("$next")
            }
        }
        else -> Column {
            Pick(info.title.text(), s.choices.map { it to s.label(it).text() }, s.value, Modifier.fillMaxWidth(), onPick = change)
            info.detail?.let { Text(it.text(), color = Ink.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 2.dp)) }
        }
    }
}

@Composable
private fun BatteryCard(vm: MainViewModel) {
    val battery by vm.meter.battery.collectAsStateWithLifecycle()
    val log by vm.meter.batteryLog.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Ink.panel).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr(R.string.battery_title), color = Ink.dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        val b = battery
        if (b == null) {
            Text(when (log) {
                BatteryLog.Unsupported -> tr(R.string.battery_unsupported)
                BatteryLog.TooBig -> tr(R.string.battery_too_big)
                BatteryLog.Waiting -> tr(R.string.battery_waiting)
                else -> tr(R.string.battery_how)
            }, fontSize = 14.sp)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("${b.percent} %", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = if (b.low) Ink.bad else Ink.text)
            Text(si(b.volts, "V", 3), fontSize = 18.sp)
            Text(b.source.label.text(), color = if (b.source == PowerSource.Battery) Ink.dim else Ink.good)
        }
        LinearProgressIndicator({ b.percent / 100f }, Modifier.fillMaxWidth(), color = if (b.low) Ink.bad else Ink.good)
        when {
            b.minutes != null -> Text(tr(if (b.measured) R.string.battery_left else R.string.battery_left_first, Battery.duration(b.minutes)), fontSize = 14.sp)
            b.source == PowerSource.Charging -> Text(tr(R.string.battery_charging_note), color = Ink.dim, fontSize = 12.sp)
        }
        Text(tr(R.string.battery_every_minute), color = Ink.dim, fontSize = 12.sp)
    }
}
