package app.zoyi.scope.core

import java.io.IOException

open class LinkClosed(override val say: Say) : IOException(say.toString()), Said

/** The link is up, but nothing answers behind it. */
class NoAnswer(say: Say) : LinkClosed(say)

/** A byte pipe to the meter: TCP, WebSocket or Bluetooth. One use: open once, close once. */
interface Transport {
    /** Low bandwidth: the session asks for fewer points and polls less. */
    val slow: Boolean

    /** Returns when bytes can flow. The callbacks may come from any thread; [onClosed] at most once matters. */
    suspend fun open(onData: (ByteArray) -> Unit, onClosed: (Say) -> Unit)
    suspend fun write(data: ByteArray)
    fun close()
}
