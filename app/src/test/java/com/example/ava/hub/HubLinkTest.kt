package com.example.ava.hub

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HubLinkTest {
    private val received = Channel<JsonObject>(Channel.UNLIMITED)
    private fun json(text: String) = hubJson.parseToJsonElement(text).jsonObject

    private fun withLink(test: suspend (HubLink, connect: () -> Socket) -> Unit) = runBlocking(Dispatchers.IO) {
        val scope = CoroutineScope(Dispatchers.IO)
        val link = HubLink(scope, port = 0, greeting = { listOf(json("""{"hello": 1}""")) }) { received.trySend(it) }
        val job = link.start()
        withTimeout(10_000) {
            while (link.localPort == null) delay(5)
            test(link) { Socket(InetAddress.getLoopbackAddress(), link.localPort!!).apply { soTimeout = 5000 } }
        }
        job.cancel()
        link.close()
    }

    @Test
    fun should_greet_and_exchange_messages() = withLink { link, connect ->
        assertFalse(link.send(json("""{"nobody": "there"}""")))
        connect().use { computer ->
            val lines = computer.getInputStream().bufferedReader()
            assertEquals("""{"hello":1}""", lines.readLine())
            link.isConnected.first { it }
            computer.getOutputStream().write("not json\n{\"a\": \"é\"}\n".toByteArray())
            assertEquals(json("""{"a": "é"}"""), received.receive())
            assertTrue(link.send(json("""{"do": "play"}""")))
            assertEquals("""{"do":"play"}""", lines.readLine())
        }
        link.isConnected.first { !it }
    }

    @Test
    fun should_only_keep_the_newest_connection() = withLink { link, connect ->
        connect().use { old ->
            val lines = old.getInputStream().bufferedReader()
            lines.readLine()
            connect().use { new ->
                assertEquals("""{"hello":1}""", new.getInputStream().bufferedReader().readLine())
                assertNull(runCatching { lines.readLine() }.getOrNull())
                new.getOutputStream().write("{\"from\": \"new\"}\n".toByteArray())
                assertEquals(json("""{"from": "new"}"""), received.receive())
                assertTrue(link.isConnected.first())
            }
        }
    }
}
