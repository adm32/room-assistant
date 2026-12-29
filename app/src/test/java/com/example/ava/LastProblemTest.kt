package com.example.ava

import com.example.ava.diagnostics.describe
import com.example.ava.diagnostics.isUpdate
import com.example.ava.diagnostics.librariesIn
import com.example.ava.esphome.entities.TextSensorEntity
import com.example.esphomeproto.api.TextSensorStateResponse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LastProblemTest {
    @Test
    fun should_tell_what_happened_and_where_but_not_the_message() {
        val text = describe(RuntimeException(IllegalStateException("http://192.168.1.2/secret")))
        assertTrue(text.startsWith("IllegalStateException, LastProblemTest.kt:"), text)
        assertContains(text, "should_tell_what_happened")
        assertFalse("192" in text)
    }

    @Test
    fun should_name_the_libraries_that_crashed() {
        val report = "\u0012/apex/lib64/bionic/libc.so\u0002abort\u0000base.apk!libtensorflowlite_jni.so\u0001libc.so"
        assertEquals("libc.so, libtensorflowlite_jni.so", librariesIn(report))
    }

    @Test
    fun should_not_call_an_update_a_problem() {
        assertTrue(isUpdate("[FORCE STOP] stop io.github.adm32.roomassistant due to pkg removed"))
        assertTrue(isUpdate("stop io.github.adm32.roomassistant due to installPackageLI"))
        assertFalse(isUpdate("[FORCE STOP] stop io.github.adm32.roomassistant due to from process:com.miui.securitycenter"))
    }

    @Test
    fun should_shorten_the_text_for_home_assistant() = runTest {
        val entity = TextSensorEntity(1, "Last Problem", "last_problem", "", flowOf("x".repeat(400)))
        assertEquals(255, (entity.subscribe().first() as TextSensorStateResponse).state.length)
    }
}
