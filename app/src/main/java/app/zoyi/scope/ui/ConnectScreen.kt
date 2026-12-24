package app.zoyi.scope.ui

import app.zoyi.scope.R
import app.zoyi.scope.core.Say
import app.zoyi.scope.core.said
import app.zoyi.scope.core.say
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zoyi.scope.LinkKind
import app.zoyi.scope.LinkState
import app.zoyi.scope.MainViewModel
import app.zoyi.scope.Target
import app.zoyi.scope.link.Found
import app.zoyi.scope.link.scanMeters
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withTimeoutOrNull

private val bluetoothPermissions = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

@Composable
fun ConnectScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val state by vm.link.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val auto by vm.autoReconnect.collectAsStateWithLifecycle()
    fun allowed() = bluetoothPermissions.filter { it != Manifest.permission.ACCESS_COARSE_LOCATION }.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    var scan by remember { mutableIntStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Say?>(null) }
    var pending by remember { mutableStateOf<Target?>(null) }
    val found = remember { mutableStateMapOf<String, Found>() }
    var address by rememberSaveable { mutableStateOf(recent.firstOrNull { it.kind != LinkKind.Bluetooth }?.address ?: "192.168.4.1") }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) { problem = null; pending?.let(vm::connect) ?: scan++ }
        else problem = say(R.string.no_permission)
        pending = null
    }
    LaunchedEffect(scan) {
        if (scan == 0) return@LaunchedEffect
        scanning = true
        found.clear()
        problem = null
        withTimeoutOrNull(12_000) { scanMeters(context).catch { problem = it.said() }.collect { found[it.address] = it } }
        scanning = false
        if (found.isEmpty() && problem == null) problem = say(R.string.none_found)
    }
    fun connect(t: Target) {
        scanning = false
        scan = 0
        if (t.kind == LinkKind.Bluetooth && !allowed()) { pending = t; ask.launch(bluetoothPermissions) } else vm.connect(t)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state == LinkState.Connecting) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 3.dp)
                Text(status?.text().orEmpty(), Modifier.weight(1f))
                Key(tr(R.string.cancel)) { vm.disconnect() }
            }
        }
        if (recent.isNotEmpty()) {
            Title(tr(R.string.recent))
            for (t in recent) Device(t.name, if (t.kind == LinkKind.Bluetooth) "Bluetooth" else if (t.kind == LinkKind.Tcp) "Wi-Fi (TCP)" else "Wi-Fi", onForget = { vm.forget(t) }) { connect(t) }
        }
        Title("Bluetooth")
        Key(if (scanning) tr(R.string.searching) else tr(R.string.search), Modifier.fillMaxWidth(), true, enabled = !scanning) { if (allowed()) scan++ else ask.launch(bluetoothPermissions) }
        for (f in found.values.sortedByDescending { it.signal ?: Int.MIN_VALUE }) Device(f.name, f.signal?.let { tr(R.string.signal, it) } ?: tr(R.string.already_paired)) { connect(Target(LinkKind.Bluetooth, f.address, f.name)) }
        problem?.let { Text(it.text(), color = Ink.trigger, fontSize = 14.sp) }
        Title("Wi-Fi")
        OutlinedTextField(address, { address = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr(R.string.address)) },
            supportingText = { Text(tr(R.string.address_hint)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Key(tr(R.string.connect), Modifier.weight(1f), true, enabled = address.isNotEmpty()) { connect(Target(LinkKind.WebSocket, address, address)) }
            Key(tr(R.string.connect_tcp), Modifier.weight(1f), enabled = address.isNotEmpty()) { connect(Target(LinkKind.Tcp, address, address)) }
        }
        SwitchRow(tr(R.string.auto_reconnect), auto, tr(R.string.auto_reconnect_detail)) { vm.setAutoReconnect(it) }
    }
}

@Composable
private fun Device(name: String, detail: String, onForget: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Ink.panel).clickable(onClick = onClick).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) { Text(name, fontWeight = FontWeight.SemiBold); Text(detail, color = Ink.dim, fontSize = 13.sp) }
        if (onForget != null) TextButton(onForget) { Text(tr(R.string.forget)) } else Text(tr(R.string.connect), color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 14.dp))
    }
}
