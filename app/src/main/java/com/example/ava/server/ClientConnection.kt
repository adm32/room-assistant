package com.example.ava.server

import com.example.esphomeproto.AsynchronousCodedChannel
import com.example.esphomeproto.api.pingRequest
import com.google.protobuf.MessageLite
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.IOException
import java.nio.channels.AsynchronousSocketChannel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class ClientConnection(
    socket: AsynchronousSocketChannel,
    private val pingAfter: Duration = 40.seconds,
    private val closeAfter: Duration = 90.seconds
) : AutoCloseable {
    private val isClosed = AtomicBoolean(false)
    private val channel = AsynchronousCodedChannel(socket)
    private val sendMutex = Mutex()

    @Volatile
    private var lastMessage = TimeSource.Monotonic.markNow()

    fun readMessages() =
        flow {
            while (true) {
                val message = channel.readMessage()
                lastMessage = TimeSource.Monotonic.markNow()
                emit(message)
            }
        }.catch {
            // Exception is expected if client was manually closed. Anything can be sent to an open
            // port, so data that isn't understood only ends this connection.
            if (!isClosed.get())
                Timber.e(it, "Error reading from socket")
        }

    /**
     * Closes the connection if nothing was received for a while, for example because the client
     * lost its power. Home Assistant couldn't connect again as long as the old connection is open.
     */
    suspend fun closeWhenSilent() = coroutineScope {
        while (true) {
            val silence = lastMessage.elapsedNow()
            if (silence >= closeAfter) break
            // Not awaited, sending gets stuck if the client is gone
            if (silence >= pingAfter) launch { sendMessage(pingRequest { }) }
            delay(pingAfter / 4)
        }
        Timber.w("Nothing received for $closeAfter, closing the connection")
        close()
    }

    suspend fun sendMessage(message: MessageLite) {
        // Multiple send requests are not allowed at the same time so hold the lock until the send is complete
        sendMutex.withLock {
            try {
                // Half a message would make everything after it unreadable for the client, so finish it
                // even if this was cancelled. Closing the connection still ends it.
                withContext(NonCancellable) { channel.writeMessage(message) }
            } catch (e: IOException) {
                // Exception is expected if client was manually closed
                if (!isClosed.get())
                    Timber.e(e, "Error writing to socket")
            }
        }
    }

    override fun close() {
        if (isClosed.compareAndSet(false, true))
            channel.close()
    }
}