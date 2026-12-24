package app.zoyi.scope.link

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import app.zoyi.scope.core.LinkClosed
import app.zoyi.scope.core.Transport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private val SERVICE = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
private val TO_METER = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
private val FROM_METER = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
private const val ATTEMPTS = 3
private const val PAIRING_VARIANT_PASSKEY = 1 // hidden in the SDK
private const val MODULE_FULL = 0x11 // ATT: insufficient resources
private val NOTIFY = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

/** [signal] is null for a paired meter that is not advertising: off, asleep, or already connected to this phone. */
data class Found(val address: String, val name: String, val signal: Int?)

/** Nearby meters. The name comes in the scan response, so the service is what identifies one. */
@SuppressLint("MissingPermission") // the screen asks before collecting
fun scanMeters(context: Context): Flow<Found> = callbackFlow {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
    if (scanner == null) { close(LinkClosed("o Bluetooth do celular está desligado")); return@callbackFlow }
    val callback = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: r.device.name
            val ours = r.scanRecord?.serviceUuids?.any { it.uuid == SERVICE } == true || name?.startsWith("OpenOSC") == true
            if (ours) trySend(Found(r.device.address, name ?: r.device.address, r.rssi))
        }
        override fun onScanFailed(code: Int) { close(LinkClosed("a busca Bluetooth falhou ($code)")) }
    }
    // A meter that Android itself keeps connected stops advertising, so a scan alone would never show it.
    for (d in adapter.bondedDevices.orEmpty()) d.name?.takeIf { it.startsWith("OpenOSC") }?.let { trySend(Found(d.address, it, null)) }
    scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
    awaitClose { runCatching { scanner.stopScan(callback) } }
}

/** Nordic UART over an encrypted link: the meter shows a PIN the first time. */
@SuppressLint("MissingPermission")
class BleTransport(private val context: Context, private val address: String, private val status: (String) -> Unit) : Transport {
    override val slow = true
    private var gatt: BluetoothGatt? = null
    private var chunk = 20
    private var receiver: BroadcastReceiver? = null

    // One GATT operation at a time, as Android demands. Each waits on its own answer.
    @Volatile private var connected = CompletableDeferred<Unit>()
    @Volatile private var discovered = CompletableDeferred<Int>()
    @Volatile private var enabled = CompletableDeferred<Int>()
    @Volatile private var written = CompletableDeferred<Int>()
    @Volatile private var sized = CompletableDeferred<Boolean>()
    @Volatile private var bonded = CompletableDeferred<Boolean>()
    @Volatile private var pinAsked = false
    @Volatile private var lost: String? = null

    override suspend fun open(onData: (ByteArray) -> Unit, onClosed: (String) -> Unit) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter?.isEnabled != true) throw LinkClosed("o Bluetooth do celular está desligado")
        val device = adapter.getRemoteDevice(address)
        listenBond(device)
        repeat(ATTEMPTS) { attempt ->
            if (attach(device, last = attempt == ATTEMPTS - 1, onData, onClosed)) return
            // Android keeps the radio link for a moment after close(): connecting right away would reuse the bad one.
            gatt?.let { it.disconnect(); it.close() }
            gatt = null
            delay(2000)
        }
    }

    /**
     * One connection. False when the packet size was not agreed: the meter may then send answers longer than
     * the phone accepts, and those are lost in silence. The [last] attempt goes on anyway.
     */
    private suspend fun attach(device: BluetoothDevice, last: Boolean, onData: (ByteArray) -> Unit, onClosed: (String) -> Unit): Boolean {
        connected = CompletableDeferred(); discovered = CompletableDeferred(); enabled = CompletableDeferred()
        written = CompletableDeferred(); sized = CompletableDeferred()
        lost = null
        chunk = 20
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, code: Int, state: Int) {
                if (gatt != null && g !== gatt) return // an attempt already given up
                if (state == BluetoothProfile.STATE_CONNECTED && code == BluetoothGatt.GATT_SUCCESS) connected.complete(Unit)
                else if (state == BluetoothProfile.STATE_DISCONNECTED) end("o Bluetooth desconectou" + if (code != 0) " (código $code)" else "")
            }
            private fun end(why: String) {
                lost = why
                val error = LinkClosed(why)
                listOf(connected, discovered, enabled, written, sized).forEach { it.completeExceptionally(error) }
                onClosed(why)
            }
            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, code: Int) {
                if (code == BluetoothGatt.GATT_SUCCESS) chunk = (mtu - 3).coerceIn(20, 244)
                sized.complete(code == BluetoothGatt.GATT_SUCCESS)
            }
            override fun onServicesDiscovered(g: BluetoothGatt, code: Int) { discovered.complete(code) }
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, code: Int) { enabled.complete(code) }
            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, code: Int) { written.complete(code) }
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                if (c.uuid == FROM_METER) onData(value.copyOf())
            }
            @Deprecated("Android 12 and older")
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < 33 && c.uuid == FROM_METER) c.value?.let { onData(it.copyOf()) }
            }
        }
        status("conectando")
        val g = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) ?: throw LinkClosed("o Bluetooth recusou a conexão")
        gatt = g
        step(20_000, "o aparelho não respondeu") { connected.await() }
        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            status("pareando")
            if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond()
            val paired = withTimeoutOrNull(90_000) { bonded.await() }
            // A module that still keeps an older pairing ignores the request: the phone gives up without ever asking the PIN.
            if (paired != true) throw LinkClosed(
                if (pinAsked) "o pareamento não terminou. Confira o PIN na tela do multímetro e tente de novo"
                else "a placa não aceitou parear. No multímetro, em Settings > Wireless Module > Bluetooth, " +
                    "desligue e ligue o Bluetooth LE e tente de novo em até 1 minuto")
            delay(500) // some phones drop the first request right after pairing
        }
        status("preparando")
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        delay(600) // a paired link is still turning encryption on, and a size request in the middle of it fails
        val agreed = g.requestMtu(247) && withTimeoutOrNull(3000) { sized.await() } == true
        if (!agreed && !last) return false
        if (!g.discoverServices()) throw LinkClosed("o Bluetooth não listou os serviços")
        step(15_000, "o Bluetooth não listou os serviços") { discovered.await() }
        val output = g.getService(SERVICE)?.getCharacteristic(FROM_METER) ?: throw LinkClosed("este aparelho não tem a comunicação do OpenOSC")
        g.setCharacteristicNotification(output, true)
        enable(g, output)
        g.setPreferredPhy(BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_OPTION_NO_PREFERRED)
        return true
    }

    private suspend fun enable(g: BluetoothGatt, output: BluetoothGattCharacteristic) {
        val switch = output.getDescriptor(NOTIFY) ?: throw LinkClosed("este aparelho não envia dados por Bluetooth")
        repeat(3) { attempt ->
            enabled = CompletableDeferred()
            val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val sent = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(switch, value) == BluetoothStatusCodes.SUCCESS
            else @Suppress("DEPRECATION") { switch.value = value; g.writeDescriptor(switch) }
            if (sent && step(30_000, "o aparelho não aceitou enviar dados") { enabled.await() } == BluetoothGatt.GATT_SUCCESS) return
            delay(400L * (attempt + 1))
        }
        throw LinkClosed("o aparelho recusou o Bluetooth. Remova-o nos ajustes de Bluetooth do celular e pareie de novo")
    }

    override suspend fun write(data: ByteArray) {
        val g = gatt ?: throw LinkClosed("não conectado")
        val input = g.getService(SERVICE)?.getCharacteristic(TO_METER) ?: throw LinkClosed("não conectado")
        // The Wireless Module takes acknowledged writes only: the answer tells that it had room for the command.
        val type = if (input.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        var at = 0
        var full = 0
        while (at < data.size) {
            val part = data.copyOfRange(at, minOf(at + chunk, data.size))
            lost?.let { throw LinkClosed(it) }
            written = CompletableDeferred()
            var sent = false
            for (attempt in 0 until 20) {
                sent = if (Build.VERSION.SDK_INT >= 33)
                    g.writeCharacteristic(input, part, type) == BluetoothStatusCodes.SUCCESS
                else @Suppress("DEPRECATION") {
                    input.writeType = type
                    input.value = part
                    g.writeCharacteristic(input)
                }
                if (sent) break
                delay(10) // another operation is still in progress
            }
            if (!sent) throw LinkClosed("o Bluetooth não enviou o comando")
            val code = step(5000, "o Bluetooth não enviou o comando") { written.await() }
            if (code == MODULE_FULL && full++ < 100) { delay(20); continue } // nothing of this part was taken
            if (code != BluetoothGatt.GATT_SUCCESS) throw LinkClosed("o aparelho não aceitou o comando (código $code)")
            at += part.size
        }
    }

    private suspend fun <T : Any> step(ms: Long, failure: String, wait: suspend () -> T): T =
        withTimeoutOrNull(ms) { wait() } ?: throw LinkClosed(lost ?: failure)

    private fun listenBond(device: BluetoothDevice) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                @Suppress("DEPRECATION") val d = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                if (d?.address != device.address) return
                if (intent.action == BluetoothDevice.ACTION_PAIRING_REQUEST) {
                    val kind = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)
                    if (kind == BluetoothDevice.PAIRING_VARIANT_PIN || kind == PAIRING_VARIANT_PASSKEY) {
                        pinAsked = true
                        status("digite o PIN que o multímetro mostra")
                    }
                    return
                }
                val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0)
                val before = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, 0)
                if (state == BluetoothDevice.BOND_BONDED) bonded.complete(true)
                else if (state == BluetoothDevice.BOND_NONE && before == BluetoothDevice.BOND_BONDING) bonded.complete(false)
            }
        }
        val events = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_PAIRING_REQUEST) }
        // System broadcast: it reaches a receiver that is not exported.
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, events, Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(r, events)
        receiver = r
    }

    override fun close() {
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        gatt?.let { runCatching { it.disconnect(); it.close() } }
        gatt = null
    }
}
