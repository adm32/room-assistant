package com.example.ava

import com.example.ava.server.ClientConnection
import com.example.ava.server.ServerImpl
import com.example.esphomeproto.api.HelloRequest
import com.example.esphomeproto.api.pingRequest
import com.example.esphomeproto.api.voiceAssistantAudio
import com.google.protobuf.ByteString
import com.google.protobuf.CodedInputStream
import com.google.protobuf.MessageLite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** Uses real connections, like Home Assistant. */
class ServerTest {
    private val port = ServerSocket(0).use { it.localPort }
    private val messages = Channel<MessageLite>(Channel.UNLIMITED)

    private fun withServer(server: ServerImpl = ServerImpl(), test: suspend (ServerImpl) -> Unit) = runBlocking {
        val job = server.start(port).onEach { messages.send(it) }.launchIn(this)
        try {
            withTimeout(20_000) { test(server) }
        } finally {
            job.cancel()
            server.close()
        }
    }

    private suspend fun connect(): Socket = withContext(Dispatchers.IO) {
        repeat(50) {
            runCatching { return@withContext Socket("127.0.0.1", port) }
            delay(50)
        }
        error("The server doesn't listen")
    }

    /** An empty message: a zero, the size and the type. */
    private suspend fun Socket.send(type: Int) = withContext(Dispatchers.IO) {
        getOutputStream().write(byteArrayOf(0, 0, type.toByte()))
    }

    private suspend fun assertStillWorks() = connect().use {
        it.send(HELLO)
        assertTrue(messages.receive() is HelloRequest)
    }

    @Test
    fun should_keep_working_after_a_client_that_sends_something_else() = withServer {
        for (data in listOf("GET / HTTP/1.1\r\n\r\n".toByteArray(), byteArrayOf(1, 0, 0), HUGE_MESSAGE))
            connect().use { socket ->
                withContext(Dispatchers.IO) {
                    socket.getOutputStream().write(data)
                    runCatching { socket.getInputStream().read() } // Until the server closes it
                }
            }
        assertStillWorks()
    }

    @Test
    fun should_let_home_assistant_back_in_after_its_connection_died() = withServer(
        ServerImpl { ClientConnection(it, pingAfter = 100.milliseconds, closeAfter = 400.milliseconds) }
    ) { server ->
        val dead = connect()
        dead.send(HELLO)
        assertTrue(messages.receive() is HelloRequest)
        assertStillWorks()
        dead.close()
        server.isConnected.first { !it }
    }

    @Test
    fun should_stay_connected_while_the_client_answers_pings() = withServer(
        ServerImpl { ClientConnection(it, pingAfter = 100.milliseconds, closeAfter = 400.milliseconds) }
    ) { server ->
        connect().use { socket ->
            repeat(10) {
                val ping = withContext(Dispatchers.IO) { ByteArray(3).also { socket.getInputStream().read(it) } }
                assertEquals(listOf<Byte>(0, 0, PING), ping.toList())
                socket.send(PONG)
            }
            assertTrue(server.isConnected.first())
        }
    }

    @Test
    fun should_finish_a_message_that_was_cancelled_halfway() = withServer { server ->
        connect().use { socket ->
            server.isConnected.first { it }
            // More than the network takes at once, so that it waits for the client
            val large = voiceAssistantAudio { data = ByteString.copyFrom(ByteArray(32 * 1024 * 1024)) }
            coroutineScope {
                val sending = launch { server.sendMessage(large) }
                delay(500)
                assertTrue(sending.isActive)
                sending.cancel()
                launch { server.sendMessage(pingRequest { }) }
                withContext(Dispatchers.IO) {
                    val input = CodedInputStream.newInstance(socket.getInputStream())
                    assertEquals(0, input.readRawByte())
                    val size = input.readRawVarint32()
                    assertEquals(large.serializedSize, size)
                    input.readRawVarint32()
                    input.skipRawBytes(size)
                    assertEquals(listOf<Byte>(0, 0, PING), List(3) { input.readRawByte() })
                }
            }
        }
    }

    private companion object {
        const val HELLO = 1
        const val PING: Byte = 7
        const val PONG = 8
        val HUGE_MESSAGE = byteArrayOf(0, -1, -1, -1, -1, 7, 1)
    }
}
