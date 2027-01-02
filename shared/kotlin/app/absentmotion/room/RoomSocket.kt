package app.absentmotion.room

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

internal class RoomRefused(val status: Int) : IOException("room refused $status")

internal interface RoomPipe : Closeable {
    val waiting: Long
    fun send(to: Int, body: ByteArray): Boolean
    fun order(text: String): Boolean
}

internal class RoomSocket(
    private val onText: (String) -> Unit, private val onData: (Int, ByteArray) -> Unit, private val onClosed: (Int) -> Unit, private val plain: Boolean = false,
) : RoomPipe {
    private class Out(val kind: Int, val body: ByteArray)

    private val queue = LinkedBlockingQueue<Out>()
    private val held = AtomicLong()
    private val closed = AtomicBoolean()
    private var socket: Socket? = null
    override val waiting: Long get() = held.get()

    fun connect(server: String, room: String, headers: Map<String, String>) {
        val host = server.substringBefore(':')
        val port = server.substringAfter(':', "").toIntOrNull() ?: if (plain) 80 else 443
        val raw = open(host, port)
        socket = raw
        try {
            raw.soTimeout = CONNECT_MS
            raw.tcpNoDelay = true
            val key = Base64.getEncoder().encodeToString(RoomCrypto.bytes(16))
            val request = buildString {
                append("GET /room/$room HTTP/1.1\r\nHost: $server\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\nUser-Agent: AbsentMotion\r\n")
                for ((name, value) in headers) { require(value.none { it < ' ' || it > '~' }); append("$name: $value\r\n") }
                append("\r\n")
            }
            raw.getOutputStream().apply { write(request.toByteArray(Charsets.US_ASCII)); flush() }
            val input = BufferedInputStream(raw.getInputStream(), 64 * 1024)
            val lines = head(input)
            val status = lines.first().split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("bad answer")
            if (status != 101) throw RoomRefused(status)
            val wanted = Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
            if (lines.none { it.substringBefore(':').equals("Sec-WebSocket-Accept", true) && it.substringAfter(':').trim() == wanted }) throw IOException("bad answer")
            raw.soTimeout = QUIET_MS
            thread(name = "room-in", isDaemon = true) { listen(input) }
            thread(name = "room-out", isDaemon = true) { speak(raw) }
        } catch (e: Throwable) {
            runCatching { raw.close() }
            throw e
        }
    }

    private fun open(host: String, port: Int): Socket {
        val base = Socket()
        base.connect(InetSocketAddress(host, port), CONNECT_MS)
        if (plain) return base
        val secure = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(base, host, port, true) as SSLSocket
        try {
            secure.soTimeout = CONNECT_MS
            secure.enabledProtocols = secure.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
            secure.sslParameters = secure.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            secure.startHandshake()
        } catch (e: Throwable) { runCatching { secure.close() }; throw e }
        return secure
    }

    private fun head(input: InputStream): List<String> {
        val out = ByteArrayOutputStream()
        while (out.size() < 16 * 1024) {
            val c = input.read()
            if (c < 0) throw IOException("closed")
            out.write(c)
            val b = out.toByteArray()
            if (c == 10 && b.size >= 4 && b[b.size - 2].toInt() == 13 && b[b.size - 3].toInt() == 10 && b[b.size - 4].toInt() == 13) return String(b, Charsets.ISO_8859_1).trim().split("\r\n")
        }
        throw IOException("bad answer")
    }

    override fun send(to: Int, body: ByteArray): Boolean = push(2, byteArrayOf(to.toByte()) + body)

    override fun order(text: String): Boolean = push(1, text.toByteArray())

    private fun push(kind: Int, body: ByteArray): Boolean {
        if (closed.get()) return false
        held.addAndGet(body.size.toLong())
        return queue.offer(Out(kind, body))
    }

    private fun speak(raw: Socket) {
        try {
            val out = raw.getOutputStream().buffered(64 * 1024)
            while (!closed.get()) {
                val next = queue.poll(PING_MS, TimeUnit.MILLISECONDS) ?: Out(1, "ping".toByteArray())
                write(out, next.kind, next.body)
                held.updateAndGet { maxOf(0, it - next.body.size) }
                if (next.kind == 8) break
                if (queue.isEmpty()) out.flush()
            }
            out.flush()
        } catch (_: Exception) { finish(1006) }
    }

    private fun write(out: java.io.OutputStream, kind: Int, body: ByteArray) {
        out.write(0x80 or kind)
        when {
            body.size < 126 -> out.write(0x80 or body.size)
            body.size < 65536 -> { out.write(0x80 or 126); out.write(body.size ushr 8); out.write(body.size) }
            else -> { out.write(0x80 or 127); for (s in 56 downTo 0 step 8) out.write((body.size.toLong() ushr s).toInt()) }
        }
        val mask = RoomCrypto.bytes(4)
        out.write(mask)
        out.write(ByteArray(body.size) { (body[it].toInt() xor mask[it and 3].toInt()).toByte() })
    }

    private fun listen(input: InputStream) {
        var code = 1006
        try {
            val parts = ByteArrayOutputStream()
            var kind = 0
            fun byte(): Int = input.read().also { if (it < 0) throw IOException("closed") }
            while (true) {
                val first = byte()
                val second = byte()
                if (first and 0x70 != 0 || second and 0x80 != 0) throw IOException("bad frame")
                var size = (second and 0x7F).toLong()
                if (size == 126L) size = (byte().toLong() shl 8) or byte().toLong() else if (size == 127L) { size = 0; repeat(8) { size = (size shl 8) or byte().toLong() } }
                if (size < 0 || size + parts.size() > MAX) throw IOException("too big")
                val body = ByteArray(size.toInt())
                var at = 0
                while (at < body.size) at += input.read(body, at, body.size - at).also { if (it < 0) throw IOException("closed") }
                when (val op = first and 0x0F) {
                    8 -> { code = if (body.size >= 2) ((body[0].toInt() and 255) shl 8) or (body[1].toInt() and 255) else 1005; break }
                    9 -> push(10, body)
                    10 -> Unit
                    0, 1, 2 -> {
                        if (op != 0) { kind = op; parts.reset() }
                        parts.write(body)
                        if (first and 0x80 != 0) {
                            val whole = parts.toByteArray()
                            parts.reset()
                            if (kind == 1) { val text = String(whole, Charsets.UTF_8); if (text != "pong") onText(text) } else if (whole.size > 1) onData(whole[0].toInt() and 255, whole.copyOfRange(1, whole.size))
                        }
                    }
                    else -> throw IOException("bad frame")
                }
            }
        } catch (_: Exception) {}
        finish(code)
    }

    private fun finish(code: Int) {
        if (!closed.compareAndSet(false, true)) return
        queue.clear()
        runCatching { socket?.close() }
        onClosed(code)
    }

    override fun close() {
        if (closed.get()) return
        queue.offer(Out(8, byteArrayOf(3, (1000 - 768).toByte())))
        thread(name = "room-close", isDaemon = true) { Thread.sleep(1_500); finish(1000) }
    }

    private companion object {
        const val CONNECT_MS = 15_000
        const val QUIET_MS = 70_000
        const val PING_MS = 25_000L
        const val MAX = 1L shl 20
    }
}
