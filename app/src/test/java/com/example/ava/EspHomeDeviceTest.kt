package com.example.ava

import com.example.ava.esphome.EspHomeDevice
import com.example.ava.esphome.entities.SwitchEntity
import com.example.ava.esphome.voiceassistant.VoiceAssistant
import com.example.ava.server.Server
import com.example.ava.stubs.StubVoiceInput
import com.example.ava.stubs.StubVoiceOutput
import com.example.esphomeproto.api.PingResponse
import com.example.esphomeproto.api.deviceInfoResponse
import com.example.esphomeproto.api.pingRequest
import com.example.esphomeproto.api.switchCommandRequest
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertTrue

class EspHomeDeviceTest {
    private class StubServer : Server {
        val received = MutableSharedFlow<MessageLite>()
        val sent = mutableListOf<MessageLite>()
        override val isConnected = MutableStateFlow(true)
        override fun start(port: Int) = received
        override fun disconnectCurrentClient() {}
        override suspend fun sendMessage(message: MessageLite) {
            sent += message
        }

        override fun close() {}
    }

    @Test
    fun should_keep_working_after_a_failed_command() = runTest {
        val server = StubServer()
        val device = EspHomeDevice(
            coroutineContext = coroutineContext,
            server = server,
            deviceInfo = deviceInfoResponse { },
            voiceAssistant = VoiceAssistant(coroutineContext, StubVoiceInput(), StubVoiceOutput()),
            entities = listOf(
                SwitchEntity(1, "Broken", "broken", getState = MutableStateFlow(false)) { error("The lamp is gone") }
            )
        )
        device.start()
        runCurrent()

        server.received.emit(switchCommandRequest { key = 1; state = true })
        server.received.emit(pingRequest { })
        runCurrent()

        assertTrue(server.sent.last() is PingResponse)
        device.close()
    }
}
