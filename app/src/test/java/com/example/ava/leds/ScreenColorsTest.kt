package com.example.ava.leds

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration

class ScreenColorsTest {
    private class FakeLink : LedLink {
        val sent = CopyOnWriteArrayList<String>()
        override var isConnected = false

        override suspend fun send(commands: List<ByteArray>, pause: Duration) {
            isConnected = true
            sent += commands.map { it.hex() }
        }

        override fun close() {
            isConnected = false
        }
    }

    private val job = Job()
    private val links = List(2) { FakeLink() }
    private val strips = links.map { LedStrip(job + Dispatchers.Default, LedModel.forName("ELK-BLEDOM")!!, it) }
    private val port = DatagramSocket(0).use { it.localPort }
    private val screenColors = ScreenColors(job, port, strips)
    private val client = DatagramSocket().apply { soTimeout = 300 }

    @After
    fun close() {
        client.close()
        screenColors.close()
        job.cancel()
    }

    private fun message(type: Int, session: Int, number: Int, vararg colors: Int) =
        ByteBuffer.allocate(13 + colors.size).putInt(0x52415343).put(type.toByte())
            .putShort(session.toShort()).putInt(number).put(20).put((colors.size / 3).toByte())
            .apply { colors.forEach { put(it.toByte()) } }.array()

    private fun send(data: ByteArray) =
        client.send(DatagramPacket(data, data.size, InetAddress.getLoopbackAddress(), port))

    /** Type, session, number and strip of the next answer, null if there is none. */
    private fun answer(): List<Int>? {
        val packet = DatagramPacket(ByteArray(64), 64)
        return try {
            client.receive(packet)
            ByteBuffer.wrap(packet.data, 0, packet.length).run {
                assertEquals(0x52415341, getInt())
                listOf(get().toInt(), getShort().toInt() and 0xffff, getInt(), get().toInt())
            }
        } catch (_: java.net.SocketTimeoutException) {
            null
        }
    }

    private fun waitUntilReady() {
        repeat(20) {
            send(message(0, 7, 1))
            if (answer() != null) {
                while (answer() != null) Unit
                return
            }
        }
        error("No answer")
    }

    @Test
    fun should_answer_with_the_number_of_strips() {
        waitUntilReady()
        send(message(0, 60000, 5))
        assertEquals(listOf(0, 60000, 5, 2), answer())
    }

    @Test
    fun should_show_colors_until_someone_chooses_one() {
        waitUntilReady()
        val white = LedState(on = true)
        strips.forEach { it.set(white) }
        Thread.sleep(200)
        links.forEach { it.sent.clear() }

        send(message(1, 9, 1, 255, 0, 16, 1, 2, 3))
        assertEquals(setOf(listOf(1, 9, 1, 0), listOf(1, 9, 1, 1)), setOf(answer(), answer()))
        assertEquals("7e 00 05 03 ff 00 10 00 ef", links[0].sent.last().spaced())
        assertEquals("7e 00 05 03 01 02 03 00 ef", links[1].sent.last().spaced())

        // One that arrives late
        send(message(1, 9, 0, 0, 0, 0, 0, 0, 0))
        assertNull(answer())

        // Dimming or switching the light is no reason to stop
        strips[0].set(white.copy(brightness = 0.5f))
        send(message(1, 9, 2, 1, 1, 1, 1, 1, 1))
        assertEquals(setOf(listOf(1, 9, 2, 0), listOf(1, 9, 2, 1)), setOf(answer(), answer()))

        strips[1].set(white.copy(red = 0f))
        repeat(2) {
            send(message(1, 9, 3 + it, 9, 9, 9, 9, 9, 9))
            assertEquals(listOf(2, 9, 3 + it, 0), answer())
        }
        assertNull(answer())

        // Someone started it again
        send(message(1, 10, 1, 9, 9, 9, 9, 9, 9))
        assertEquals(setOf(listOf(1, 10, 1, 0), listOf(1, 10, 1, 1)), setOf(answer(), answer()))
    }

    @Test
    fun should_ignore_anything_else() {
        waitUntilReady()
        val valid = message(1, 9, 1, 1, 2, 3)
        listOf(
            ByteArray(0), ByteArray(200), valid.copyOf(12), valid.copyOf(15), valid + 1,
            valid.copyOf().also { it[4] = 9 }, valid.copyOf().also { it[0] = 0 }
        ).forEach {
            assertNull(ScreenMessage.parse(it, it.size))
            send(it)
        }
        assertNull(answer())
        send(message(0, 1, 1))
        assertEquals(listOf(0, 1, 1, 2), answer())
    }

    private fun String.spaced() = lowercase().filter { it.isLetterOrDigit() }.chunked(2).joinToString(" ")
}
