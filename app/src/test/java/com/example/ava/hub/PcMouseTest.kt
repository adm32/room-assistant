package com.example.ava.hub

import com.example.ava.hub.ui.MousePhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.util.Collections
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcMouseTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** The example of RFC 5903. The computer's own test has the same numbers. */
    @Test
    fun should_find_the_same_secret_as_the_computer() {
        val curve = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
            .getParameterSpec(ECParameterSpec::class.java)
        val private = KeyFactory.getInstance("EC").generatePrivate(
            ECPrivateKeySpec(BigInteger("C88F01F510D9AC3F70A292DAA2316DE544E9AAB8AFE84049C62A9C57862D1433", 16), curve)
        )
        val own = "DAD0B65394221CF9B051E1FECA5787D098DFE637FC90B9EF945D0C37725811805271A0461CDB8252D61F1C456FA3E59AB1F45B33ACCF5F58389E0577B8990BB3"
        val file = File(folder.root, "key").apply { writeText(private.encoded.toText() + "\n" + hex(own).toText()) }
        val other = "D12DFB5289C8D4F81208B70270398C342296970A0BCCB74C736FC7554494BF6356FBF3CA366CC23E8157854C13C58D6AAC23F046ADA30F8353E74F33039872AB"
        assertContentEquals(
            hex("0519DC09B36EFAD1D00AEF1D5B53B100202EB910B5DE0DEDE75F190A357A367D"), MouseKey.load(file).secretWith(hex(other))
        )
        assertNull(MouseKey.make().secretWith(ByteArray(64)), "a point beside the curve")
    }

    @Test
    fun should_agree_with_another_phone_key_and_keep_its_own() {
        val file = File(folder.root, "key")
        val one = MouseKey.load(file)
        val two = MouseKey.make()
        assertContentEquals(one.secretWith(two.public), two.secretWith(one.public))
        assertContentEquals(one.public, MouseKey.load(file).public)
    }

    @Test
    fun should_seal_like_the_computer_expects() {
        val session = MouseSession(ByteArray(32) { it.toByte() }, ByteArray(16) { 7 }, ByteArray(16) { 9 })
        assertEquals(
            "AAAAAAAAAAUAAwYJDA8SFRgbHiEkJyotokD0pHVbkIraq9iJ0XhoQ6bcKIQUBTvGDFxTTHd7PYoHu5V3Q7yi7njQfYjpo3st",
            session.seal("""[{"t":"árvíz"}]""", 5, ByteArray(16) { (it * 3).toByte() })
        )
        assertEquals("384 797", codeOf(ByteArray(16) { 7 }, ByteArray(16) { 9 }))
    }

    @Test
    fun should_join_small_steps_that_wait() {
        val touches = Touches()
        repeat(5) { touches.step(Touches.MOVE, 0.5f, -1f) }
        touches.step(Touches.WHEEL, 0f, 7.5f)
        touches.add(json("""{"r": true}"""))
        touches.set("l", 3)
        touches.set("l", 9)
        assertEquals("""[{"m":[2,-5]},{"w":[0,7]},{"r":true},{"l":9}]""", touches.take().toString())
        assertNull(touches.take())
        touches.step(Touches.WHEEL, 0f, 0.5f)
        assertEquals("""[{"w":[0,1]}]""", touches.take().toString(), "what was left counts the next time")
        touches.step(Touches.ZOOM, 0f, 12f)
        assertEquals("""[{"z":12}]""", touches.take().toString())
    }

    private fun json(text: String) = hubJson.parseToJsonElement(text).jsonObject

    /** Plays the computer. */
    private inner class Pc(file: File = File(folder.root, "mouse")) {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val key = MouseKey.make()
        val lines: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val isThere = MutableStateFlow(true)
        var started = 0
        val mouse = PcMouse(scope, file, isThere, { line -> isThere.value && line()?.let(lines::add) != null }) { ++started > 0 }

        init {
            mouse.start()
        }

        fun asked(): JsonObject? = synchronized(lines) { lines.toList() }.map(::json).lastOrNull { "key" in (it["mouse"] as? JsonObject).orEmpty() }?.get("mouse")?.jsonObject
        suspend fun open(): JsonObject {
            mouse.open()
            while (asked() == null) delay(5)
            return asked()!!
        }

        fun say(state: String, more: String = "") = mouse.hear(json("""{"mouse":{"state":"$state","key":"${key.public.toText()}"$more}}"""))
        fun allow() = say("on", ""","salt":"${ByteArray(16).toText()}","name":"DESK"""")
        val phase get() = mouse.view.value.phase
    }

    private fun withPc(test: suspend (Pc) -> Unit) = runBlocking {
        val pc = Pc()
        try {
            withTimeout(20_000) { test(pc) }
        } finally {
            pc.scope.cancel()
        }
    }

    @Test
    fun should_show_the_number_until_it_is_allowed() = withPc { pc ->
        pc.mouse.click(0)
        val asked = pc.open()
        assertEquals(64, asked["key"]!!.jsonPrimitive.content.toBytes()!!.size)
        assertTrue(pc.say("asking"))
        assertEquals(MousePhase.ASKING, pc.phase)
        assertEquals(codeOf(asked["key"]!!.jsonPrimitive.content.toBytes()!!, pc.key.public), pc.mouse.view.value.code)
        pc.mouse.click(0)
        assertFalse(pc.lines.any { "\"x\"" in it }, "nothing is sent before that")
        pc.allow()
        assertEquals(MousePhase.READY, pc.phase)
        assertEquals("DESK", pc.mouse.view.value.name)
        pc.mouse.click(0)
        assertEquals(2, pc.lines.count { it.startsWith("{\"x\":\"") })
        pc.mouse.hear(json("""{"volume":{"level":40,"isMuted":true}}"""))
        assertEquals(40, pc.mouse.view.value.volume)
        assertFalse(pc.mouse.hear(json("""{"widgets":[]}""")))
    }

    @Test
    fun should_ask_about_another_computer() = withPc { pc ->
        pc.open()
        pc.allow()
        val other = Pc()
        try {
            other.open()
            other.allow()
            assertEquals(MousePhase.OTHER_PC, other.phase)
            other.mouse.click(0)
            assertFalse(other.lines.any { "\"x\"" in it })
            other.mouse.trust()
            assertEquals(MousePhase.READY, other.phase)
        } finally {
            other.scope.cancel()
        }
    }

    @Test
    fun should_ask_what_is_in_front() = withPc { pc ->
        pc.open()
        pc.allow()
        val answer = pc.scope.async { pc.mouse.front() }
        while (pc.lines.none { it.startsWith("{\"x\"") }) delay(5)
        pc.mouse.hear(json("""{"front":{"id":"1-2","name":"Game"}}"""))
        assertEquals("Game", assertNotNull(answer.await()).name)
    }

    @Test
    fun should_turn_on_a_computer_that_is_off() = withPc { pc ->
        pc.isThere.value = false
        pc.mouse.open()
        pc.mouse.view.first { it.phase == MousePhase.NO_PC }
        pc.mouse.turnOnPc()
        assertEquals(1, pc.started)
        assertEquals(MousePhase.STARTING, pc.phase)
        pc.isThere.value = true
        while (pc.asked() == null) delay(5)
        pc.allow()
        assertEquals(MousePhase.READY, pc.phase)
    }
}
