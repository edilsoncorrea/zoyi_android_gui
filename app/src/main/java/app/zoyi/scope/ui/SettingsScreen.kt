package app.zoyi.scope.ui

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
                Text("Lendo os ajustes do multímetro", color = Ink.dim)
            }
            all.isEmpty() -> Text("Este aparelho não permite mudar os ajustes pelo app.", color = Ink.dim)
            else -> {
                for (group in SettingGroup.entries) {
                    // A setting with a single choice has nothing to change.
                    val shown = SettingInfo.all.filter { it.group == group }.mapNotNull { i -> all.firstOrNull { it.path == i.path } }.filter { it.isSwitch || it.info?.range != null || it.choices.size > 1 }
                    if (shown.isEmpty()) continue
                    Title(group.title)
                    for (s in shown) Setting(s) { vm.meter.setSetting(s.path, it) }
                }
                Text("O multímetro guarda as mudanças ao ser desligado normalmente.", color = Ink.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun Setting(s: DeviceSetting, change: (String) -> Unit) {
    val info = s.info ?: return
    val range = info.range
    when {
        s.isSwitch -> SwitchRow(info.title, s.value == "true", info.detail) { change("$it") }
        range != null -> {
            val now = s.value.toIntOrNull() ?: range.first
            Stepper(info.title, s.label(s.value), Modifier.fillMaxWidth()) { d ->
                val next = (now + d * range.step).coerceIn(range.first, range.last)
                if (next != now) change("$next")
            }
        }
        else -> Column {
            Pick(info.title, s.choices.map { it to s.label(it) }, s.value, Modifier.fillMaxWidth(), onPick = change)
            info.detail?.let { Text(it, color = Ink.dim, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 2.dp)) }
        }
    }
}

@Composable
private fun BatteryCard(vm: MainViewModel) {
    val battery by vm.meter.battery.collectAsStateWithLifecycle()
    val log by vm.meter.batteryLog.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Ink.panel).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Bateria do multímetro", color = Ink.dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        val b = battery
        if (b == null) {
            Text(when (log) {
                BatteryLog.Unsupported -> "Este aparelho não informa a bateria agora."
                BatteryLog.TooBig -> "O registro da bateria ficou grande demais para ler por aqui. Apague o arquivo LOGS/BATTERY.CSV do multímetro para recomeçar."
                BatteryLog.Waiting -> "Esperando uma medição nova. Ela chega a cada minuto enquanto Battery log está ligado no multímetro."
                else -> "Para ver a bateria aqui, ligue no multímetro: Settings > Device > Power > Battery log. É preciso ligar de novo cada vez que ele é reiniciado."
            }, fontSize = 14.sp)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("${b.percent} %", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = if (b.low) Ink.bad else Ink.text)
            Text(si(b.volts, "V", 3), fontSize = 18.sp)
            Text(b.source.label, color = if (b.source == PowerSource.Battery) Ink.dim else Ink.good)
        }
        LinearProgressIndicator({ b.percent / 100f }, Modifier.fillMaxWidth(), color = if (b.low) Ink.bad else Ink.good)
        when {
            b.minutes != null -> Text("Restam cerca de ${Battery.duration(b.minutes)} de uso" + if (b.measured) "" else " (estimativa inicial)", fontSize = 14.sp)
            b.source == PowerSource.Charging -> Text("Durante a carga, o percentual é menos exato.", color = Ink.dim, fontSize = 12.sp)
        }
        Text("Atualiza a cada minuto.", color = Ink.dim, fontSize = 12.sp)
    }
}
