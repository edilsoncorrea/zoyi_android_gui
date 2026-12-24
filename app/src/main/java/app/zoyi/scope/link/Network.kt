package app.zoyi.scope.link

import app.zoyi.scope.R
import app.zoyi.scope.core.Say
import app.zoyi.scope.core.plain
import app.zoyi.scope.core.say
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.zoyi.scope.core.LinkClosed
import app.zoyi.scope.core.Transport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.concurrent.thread

private const val CONNECT_MS = 6000

/**
 * The Wi-Fi network, even when Android prefers mobile data because this Wi-Fi has no internet:
 * the case of the meter's own network.
 */
fun wifiSockets(context: Context): SocketFactory {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION") val wifi: Network? = manager.allNetworks.firstOrNull {
        manager.getNetworkCapabilities(it)?.run { hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true
    }
    return wifi?.socketFactory ?: SocketFactory.getDefault()
}

class TcpTransport(private val sockets: SocketFactory, private val host: String, private val port: Int) : Transport {
    override val slow = false
    private var socket: Socket? = null

    override suspend fun open(onData: (ByteArray) -> Unit, onClosed: (Say) -> Unit) = withContext(Dispatchers.IO) {
        val s = sockets.createSocket()
        socket = s
        s.connect(InetSocketAddress(host, port), CONNECT_MS)
        s.tcpNoDelay = true
        thread(name = "scpi-tcp", isDaemon = true) {
            val part = ByteArray(16384)
            val why = try {
                val input = s.getInputStream()
                while (true) {
                    val n = input.read(part)
                    if (n < 0) break
                    onData(part.copyOf(n))
                }
                say(R.string.closed_by_device)
            } catch (e: Exception) { e.message?.let(::plain) ?: say(R.string.connection_lost) }
            onClosed(why)
        }
        Unit
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        val s = socket ?: throw LinkClosed(say(R.string.not_connected))
        s.getOutputStream().write(data)
    }

    override fun close() { thread { runCatching { socket?.close() } } }
}

class WebSocketTransport(private val sockets: SocketFactory, private val host: String, private val port: Int) : Transport {
    override val slow = false
    private var client: OkHttpClient? = null
    private var socket: WebSocket? = null

    override suspend fun open(onData: (ByteArray) -> Unit, onClosed: (Say) -> Unit) {
        val opened = CompletableDeferred<Unit>()
        fun end(why: Say) {
            opened.completeExceptionally(LinkClosed(why))
            onClosed(why)
        }
        val c = OkHttpClient.Builder().socketFactory(sockets).connectTimeout(CONNECT_MS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(5, TimeUnit.SECONDS).build()
        client = c
        socket = c.newWebSocket(Request.Builder().url("ws://$host:$port/scpi").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onData(bytes.toByteArray())
            override fun onMessage(webSocket: WebSocket, text: String) = onData(text.toByteArray(Charsets.ISO_8859_1))
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); end(say(R.string.closed_by_device)) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(
                if (response?.code == 409) say(R.string.in_use) else t.message?.let(::plain) ?: say(R.string.connection_lost))
        })
        withTimeoutOrNull(CONNECT_MS + 2000L) { opened.await() } ?: throw LinkClosed(say(R.string.host_no_answer, host))
    }

    override suspend fun write(data: ByteArray) {
        if (socket?.send(data.toByteString()) != true) throw LinkClosed(say(R.string.connection_lost))
    }

    override fun close() {
        socket?.let { if (!it.close(1000, null)) it.cancel() }
        client?.dispatcher?.executorService?.shutdown()
    }
}
