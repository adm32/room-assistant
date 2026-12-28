package com.example.ava.hub

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.time.Duration.Companion.seconds

const val HUB_PORT = 6055

/** The computer says something at least every 20 seconds. */
private val SILENT_AFTER = 65.seconds
private val TRY_AGAIN_AFTER = 10.seconds

/** A wallpaper is the largest thing that is sent. */
private const val LONGEST_LINE = 16 * 1024 * 1024

/**
 * Lets a computer at home connect, which sends what the home screen shows and gets what is tapped.
 * Both send JSON objects, one per line. Only the newest connection counts.
 */
class HubLink(
    private val scope: CoroutineScope,
    private val port: Int = HUB_PORT,
    /** What the computer is told when it connects. */
    private val greeting: () -> List<JsonObject>,
    private val onMessage: (JsonObject) -> Unit
) : Closeable {
    private class Client(val socket: Socket) {
        val outgoing = Channel<() -> String?>(64, BufferOverflow.DROP_OLDEST)
        fun close() {
            outgoing.close()
            runCatching { socket.close() }
        }
    }

    private val client = MutableStateFlow<Client?>(null)
    val isConnected = client.map { it != null }
    private val server = MutableStateFlow<ServerSocket?>(null)

    /** The port it listens on, null if it doesn't (yet). */
    val localPort get() = server.value?.localPort

    fun start() = scope.launch(Dispatchers.IO) {
        while (isActive) {
            try {
                ServerSocket().use {
                    it.reuseAddress = true
                    it.bind(InetSocketAddress(port))
                    server.value = it
                    while (isActive) accept(it.accept())
                }
            } catch (e: IOException) {
                Timber.w(e, "The home screen can't be reached by the computer")
            }
            delay(TRY_AGAIN_AFTER)
        }
    }

    /** Returns whether a computer is there to get it. */
    fun send(message: JsonObject): Boolean = send { message.toString() }

    /** Asks for the [line] only when it can be sent, so that it can contain what has happened meanwhile. */
    fun send(line: () -> String?): Boolean = client.value?.outgoing?.trySend(line)?.isSuccess == true

    private fun accept(socket: Socket) {
        if (!socket.inetAddress.isAtHome()) return socket.close()
        socket.soTimeout = SILENT_AFTER.inWholeMilliseconds.toInt()
        socket.tcpNoDelay = true
        val new = Client(socket)
        for (message in greeting()) new.outgoing.trySend { message.toString() }
        client.getAndUpdate { new }?.close()
        scope.launch(Dispatchers.IO) {
            runCatching {
                val output = socket.getOutputStream()
                for (line in new.outgoing) {
                    output.write(((line() ?: continue) + "\n").toByteArray())
                    output.flush()
                }
            }
            new.close()
        }
        scope.launch(Dispatchers.IO) {
            try {
                val input = socket.getInputStream().buffered()
                while (true) {
                    val line = input.readLine() ?: break
                    // something unreadable shouldn't end the connection
                    runCatching { onMessage(hubJson.parseToJsonElement(line).jsonObject) }
                        .onFailure { Timber.w(it, "Can't read what the computer sent") }
                }
            } catch (e: IOException) {
                Timber.d("The computer is gone: ${e.message}")
            } finally {
                new.close()
                client.compareAndSet(new, null)
            }
        }
    }

    override fun close() {
        server.value?.close()
        client.getAndUpdate { null }?.close()
    }
}

private fun InetAddress.isAtHome() = isSiteLocalAddress || isLoopbackAddress || isLinkLocalAddress

/** Reads until the end of the line, null at the end of the connection. */
private fun InputStream.readLine(): String? {
    val line = ByteArrayOutputStream()
    while (true) {
        val byte = read()
        if (byte < 0) return null
        if (byte == '\n'.code) return line.toString("UTF-8")
        if (line.size() >= LONGEST_LINE) throw IOException("The line is too long")
        line.write(byte)
    }
}
