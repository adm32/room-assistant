package com.example.ava.leds

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val RETRY_DELAY = 10.seconds
private const val REQUEST_MARK = 0x52415343 // RASC
private const val ANSWER_MARK = 0x52415341 // RASA
private const val HEADER_SIZE = 13

/**
 * What a computer sends, everything in network byte order: the mark (4 bytes), the [type] (1), a
 * random number for the [session] (2), the [number] of the message (4), the shortest time between
 * two colours in milliseconds (1), how many colours follow (1), then red, green and blue for each
 * strip.
 */
internal class ScreenMessage(
    val type: Type,
    val session: Int,
    val number: Int,
    val pause: Int,
    val colors: List<List<Float>>
) {
    enum class Type { HELLO, COLORS, END }

    companion object {
        /** Null if it isn't a valid message. */
        fun parse(data: ByteArray, size: Int): ScreenMessage? {
            if (size < HEADER_SIZE) return null
            val buffer = ByteBuffer.wrap(data, 0, size)
            if (buffer.getInt() != REQUEST_MARK) return null
            val type = Type.entries.getOrNull(buffer.get().toInt()) ?: return null
            val session = buffer.getShort().toInt() and 0xffff
            val number = buffer.getInt()
            val pause = buffer.get().toInt() and 0xff
            val count = buffer.get().toInt() and 0xff
            if (buffer.remaining() != count * 3) return null
            val colors = List(count) { List(3) { (buffer.get().toInt() and 0xff) / 255f } }
            return ScreenMessage(type, session, number, pause, colors)
        }
    }
}

/** What the phone answers: the mark, the type (1), the session (2), the number (4), the strip (1). */
internal enum class ScreenAnswer {
    /** Answers a hello, with the number of strips instead of the strip. */
    HELLO,

    /** The strip got the colour with this number. */
    SHOWN,

    /** Someone chose a colour for a strip in the meantime, so the session is over. */
    REFUSED;

    fun toBytes(session: Int, number: Int, strip: Int): ByteArray = ByteBuffer.allocate(12)
        .putInt(ANSWER_MARK).put(ordinal.toByte()).putShort(session.toShort()).putInt(number)
        .put(strip.toByte()).array()
}

/**
 * Lets a computer in the same network colour the LED strips like its screen. Home Assistant would
 * be too slow for that. The colours come in single UDP packets, where a lost or late one doesn't
 * hold up the next ones.
 */
class ScreenColors(
    coroutineContext: CoroutineContext,
    private val port: Int,
    private val strips: List<LedStrip>
) : AutoCloseable {
    private val scope = CoroutineScope(coroutineContext + Job(coroutineContext.job) + Dispatchers.IO)

    @Volatile
    private var socket: DatagramSocket? = null

    private var session: Int? = null
    private var isRefused = false
    private var number = 0
    private var colorChoices = emptyList<Int>()

    init {
        // Closing the socket is the only way to stop waiting for a packet
        scope.coroutineContext.job.invokeOnCompletion { socket?.close() }
        scope.launch {
            while (isActive) {
                try {
                    DatagramSocket(port).use {
                        socket = it
                        if (isActive) receive(it)
                    }
                } catch (e: IOException) {
                    if (isActive) Timber.w(e, "Can't receive colours")
                } catch (e: RuntimeException) {
                    Timber.e(e, "Unexpected error with colours")
                }
                delay(RETRY_DELAY)
            }
        }
    }

    private fun CoroutineScope.receive(socket: DatagramSocket) {
        val packet = DatagramPacket(ByteArray(256), 256)
        while (isActive) {
            packet.length = packet.data.size
            socket.receive(packet)
            // Nobody from outside the home
            if (!packet.address.run { isSiteLocalAddress || isLoopbackAddress }) continue
            val message = ScreenMessage.parse(packet.data, packet.length) ?: continue
            handle(message, Sender(socket, packet.address, packet.port))
        }
    }

    private class Sender(val socket: DatagramSocket, val address: InetAddress, val port: Int) {
        fun send(answer: ScreenAnswer, message: ScreenMessage, strip: Int) {
            val data = answer.toBytes(message.session, message.number, strip)
            try {
                socket.send(DatagramPacket(data, data.size, address, port))
            } catch (e: IOException) {
                Timber.d(e, "Can't answer")
            }
        }
    }

    private fun handle(message: ScreenMessage, sender: Sender) {
        if (message.type == ScreenMessage.Type.HELLO)
            return sender.send(ScreenAnswer.HELLO, message, strips.size)
        if (message.session != session) {
            session = message.session
            isRefused = false
            number = message.number - 1
            colorChoices = strips.map { it.colorChoices }
        }
        // Packets can overtake each other
        if (message.number - number <= 0) return
        number = message.number
        if (isRefused || strips.map { it.colorChoices } != colorChoices) {
            isRefused = true
            return sender.send(ScreenAnswer.REFUSED, message, 0)
        }
        if (message.type == ScreenMessage.Type.END) return // The strips notice that nothing comes
        strips.zip(message.colors).forEachIndexed { index, (strip, color) ->
            strip.follow(
                FollowedColor(color[0], color[1], color[2], message.pause.milliseconds) {
                    scope.launch { sender.send(ScreenAnswer.SHOWN, message, index) }
                }
            )
        }
    }

    override fun close() {
        scope.cancel()
        socket?.close()
    }
}
