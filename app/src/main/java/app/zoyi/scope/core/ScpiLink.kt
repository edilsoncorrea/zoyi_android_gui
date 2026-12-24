package app.zoyi.scope.core

import app.zoyi.scope.R
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

class ScpiTimeout(command: String) : IOException("no answer to $command"), Said { override val say = say(R.string.no_answer_to, command) }

/**
 * Commands and answers over a [Transport]. Not thread safe: one coroutine drives it, so an answer
 * always belongs to the oldest question. After a lost answer the link is resynchronized with a
 * marker, so a late answer never pairs with a newer question.
 */
class ScpiLink(private val transport: Transport, private val log: (String) -> Unit = {}) {
    private val chunks = Channel<ByteArray>(Channel.UNLIMITED)
    private var buffer = ByteArray(1 shl 16)
    private var head = 0
    private var tail = 0
    private var marker = 170

    val slow get() = transport.slow

    suspend fun open() = transport.open({ chunks.trySend(it) }, { chunks.close(LinkClosed(it)) })
    fun close() {
        chunks.close(LinkClosed(say(R.string.connection_closed)))
        transport.close()
    }

    suspend fun send(vararg lines: String) = write(lines.asList())

    /** Sends [before] and [question] together and returns the answer line. An unknown query answers NAN. */
    suspend fun query(question: String, before: List<String> = emptyList(), timeoutMs: Long = TIMEOUT_MS): String =
        guarded {
            write(before + question)
            line(question, timeoutMs)
        }

    /** Several questions in one write: over Bluetooth this saves a round trip each. */
    suspend fun queries(questions: List<String>): List<String> = guarded {
        write(questions)
        questions.map { line(it, TIMEOUT_MS) }
    }

    /** A definite-length block (#9...), or null when the meter answers a line (NAN: nothing to send). */
    suspend fun block(
        question: String, before: List<String> = emptyList(), timeoutMs: Long = TIMEOUT_MS,
        progress: ((Int, Int) -> Unit)? = null,
    ): ByteArray? = guarded {
        write(before + question)
        need(1, question, timeoutMs)
        if (buffer[head] != '#'.code.toByte()) {
            line(question, timeoutMs)
            return@guarded null
        }
        need(2, question, TIMEOUT_MS)
        val digits = buffer[head + 1] - '0'.code
        if (digits !in 1..9) throw ScpiTimeout(question)
        need(2 + digits, question, TIMEOUT_MS)
        val size = String(buffer, head + 2, digits, Charsets.US_ASCII).toIntOrNull() ?: throw ScpiTimeout(question)
        if (size > MAX_BLOCK) throw ScpiTimeout(question)
        head += 2 + digits
        val out = ByteArray(size)
        var got = 0
        while (got < size) {
            if (head == tail) more(question, TIMEOUT_MS)
            val n = minOf(size - got, tail - head)
            buffer.copyInto(out, got, head, head + n)
            head += n
            got += n
            progress?.invoke(got, size)
        }
        line(question, TIMEOUT_MS) // the end of line after the block
        out
    }

    private suspend fun <T> guarded(exchange: suspend () -> T): T = try {
        exchange()
    } catch (e: ScpiTimeout) {
        log("! ${e.message}")
        resync()
        throw e
    }

    private suspend fun resync() {
        repeat(4) {
            marker = if (marker >= 254) 171 else marker + 1
            write(listOf("*ESE $marker", "*ESE?", "*ESE?"))
            var hits = 0
            val clean = withTimeoutOrNull(3000) {
                while (hits < 2) {
                    val text = line("*ESE?", 3000)
                    if (text.isNotEmpty()) hits = if (text == marker.toString()) hits + 1 else 0
                }
                true
            }
            if (clean == true) return
        }
        throw NoAnswer(say(R.string.stopped_answering))
    }

    private suspend fun write(lines: List<String>) {
        if (lines.isEmpty()) return
        lines.forEach { log("> $it") }
        // Small writes: OpenOSC keeps a short command buffer.
        var text = StringBuilder()
        for (l in lines) {
            if (text.isNotEmpty() && text.length + l.length > 200) {
                transport.write(text.toString().toByteArray(Charsets.US_ASCII))
                text = StringBuilder()
            }
            text.append(l).append('\n')
        }
        transport.write(text.toString().toByteArray(Charsets.US_ASCII))
    }

    private suspend fun line(question: String, timeoutMs: Long): String {
        var from = head
        while (true) {
            while (from < tail) {
                if (buffer[from] == '\n'.code.toByte()) {
                    val text = String(buffer, head, from - head, Charsets.ISO_8859_1).trim()
                    head = from + 1
                    if (text.isNotEmpty()) log("< ${text.take(200)}")
                    return text
                }
                from++
            }
            val offset = from - head
            more(question, timeoutMs)
            from = head + offset
        }
    }

    private suspend fun need(count: Int, question: String, timeoutMs: Long) {
        while (tail - head < count) more(question, timeoutMs)
    }

    /** The timeout counts from the last byte received, so a long block never expires while it flows. */
    private suspend fun more(question: String, timeoutMs: Long) {
        val data = withTimeoutOrNull(timeoutMs) { chunks.receive() } ?: throw ScpiTimeout(question)
        if (head > 0) {
            buffer.copyInto(buffer, 0, head, tail)
            tail -= head
            head = 0
        }
        if (tail + data.size > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, tail + data.size))
        data.copyInto(buffer, tail)
        tail += data.size
    }

    companion object {
        const val TIMEOUT_MS = 5000L
        private const val MAX_BLOCK = 16 shl 20
    }
}
