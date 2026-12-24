package com.example.ava

import com.example.ava.esphome.EspHomeDevice
import com.example.ava.esphome.voiceassistant.AudioResult
import com.example.ava.esphome.voiceassistant.VoiceAssistant
import com.example.ava.server.Server
import com.example.ava.services.keepRunning
import com.example.ava.stubs.StubVoiceInput
import com.example.ava.stubs.StubVoiceOutput
import com.example.esphomeproto.api.PingResponse
import com.example.esphomeproto.api.deviceInfoResponse
import com.example.esphomeproto.api.pingRequest
import com.google.protobuf.MessageLite
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class KeepRunningTest {
    private class StubServer : Server {
        val received = MutableSharedFlow<MessageLite>()
        val sent = mutableListOf<MessageLite>()
        var isClosed = false
        override val isConnected = MutableStateFlow(true)
        override fun start(port: Int) = received
        override fun disconnectCurrentClient() {}
        override suspend fun sendMessage(message: MessageLite) {
            sent += message
        }

        override fun close() {
            isClosed = true
        }
    }

    private class BrokenMicrophone : StubVoiceInput() {
        override fun start(): Flow<AudioResult> = flow {
            delay(5.seconds)
            error("The microphone is gone")
        }
    }

    @Test
    fun should_start_the_assistant_again_when_it_fails() = runTest {
        val supervisor = SupervisorJob()
        val servers = mutableListOf<StubServer>()
        val errors = mutableListOf<Throwable>()
        val job = launch {
            keepRunning(coroutineContext + supervisor, errors::add) { context ->
                val server = StubServer().also { servers += it }
                val input = if (servers.size == 1) BrokenMicrophone() else StubVoiceInput()
                EspHomeDevice(
                    coroutineContext = context,
                    server = server,
                    deviceInfo = deviceInfoResponse { },
                    voiceAssistant = VoiceAssistant(context, input, StubVoiceOutput())
                ).apply { start() }
            }
        }
        advanceTimeBy(4.seconds)
        assertEquals(1, servers.size)
        advanceTimeBy(3.seconds)

        assertEquals(listOf("The microphone is gone"), errors.map { it.message })
        assertEquals(listOf(true, false), servers.map { it.isClosed })
        servers.last().received.emit(pingRequest { })
        runCurrent()
        assertTrue(servers.last().sent.last() is PingResponse)
        job.cancel()
        supervisor.cancel()
    }

    @Test
    fun should_wait_longer_when_it_fails_again_and_again() = runTest {
        val supervisor = SupervisorJob()
        val starts = mutableListOf<Long>()
        val job = launch {
            keepRunning(coroutineContext + supervisor, {}) { context ->
                starts += currentTime / 1000
                val failing = launch(context + Job(supervisor)) { error("Always broken") }
                AutoCloseable { failing.cancel() }
            }
        }
        advanceTimeBy(3.minutes)
        assertEquals(listOf<Long>(0, 1, 3, 7, 15, 31, 63, 123), starts)
        job.cancel()
        supervisor.cancel()
    }
}
