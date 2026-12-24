package com.example.ava

import com.example.ava.esphome.voiceassistant.isConfirmation
import org.junit.Test
import kotlin.test.assertEquals

class ConfirmationTest {
    @Test
    fun should_recognize_confirmations() = listOf(
        // Home Assistant's own replies
        "A lámpa bekapcsolva", "A kapcsoló kikapcsolva", "Az összes lámpa kikapcsolva",
        "A lámpa fényereje beállítva", "A lámpa színe beállítva", "Hangerő beállítva", "Némítva",
        "Némítás feloldva", "Szüneteltetve", "Média lejátszása", "Következő lejátszása",
        "Turned on the light", "Turned off all of the lights", "Brightness set", "Volume set",
        "Paused", "Muted",
        // Gemini's
        "OK", "OK.", "Rendben!", "Kész.", "Felkapcsoltam a lámpát.", "Rendben, felkapcsoltam a lámpát.",
        "Rendben. Lekapcsoltam az asztali lámpát.", "Pirosra állítottam a LED szalagot.",
        "Kikapcsoltam a számítógépet.", "Lehalkítottam a tévét.", "Done!", "Okay, I turned on the desk lamp.",
        "I've set the LED strip to blue.",
    ).forEach { assertEquals(true, isConfirmation(it), it) }

    @Test
    fun should_speak_everything_else() = listOf(
        "", "Melyik lámpát kapcsoljam fel?", "Felkapcsoltam a lámpát. A másikat is felkapcsoljam?",
        "Sajnálom, ezt nem értettem.", "Nem találtam ilyen lámpát.", "Sajnálom, nem találtam lámpát",
        "A lámpa már fel van kapcsolva.", "Igen", "Nem", "A lámpa fel van kapcsolva.",
        "Igen, felkapcsoltam a lámpát.", "Felkapcsoltam a lámpát, de a tévét nem értem el.",
        "Időzítő beállítva 10 perc időtartamra", "Időzítő törölve", "Az ébresztőt hét órára állítottam.",
        "11:42", "7 °C felhős", "2026. december 24.", "A tej hozzáadva a listához",
        "Felkapcsoltam a lámpát. Holnap esni fog.", "Váratlan hiba történt",
        "The lamp is already on.", "Timer set for 10 minutes", "Sorry, I couldn't turn on the lamp.",
        "Which lamp do you mean?", "It's 7 degrees and cloudy.", "Media not found",
    ).forEach { assertEquals(false, isConfirmation(it), it) }

    @Test
    fun should_speak_answers_to_questions() {
        assertEquals(false, isConfirmation("A lámpa bekapcsolva", "Mi a helyzet a lámpával?"))
        assertEquals(false, isConfirmation("Turned off the lights", "What did you do?"))
        assertEquals(true, isConfirmation("Felkapcsoltam a lámpát.", "Fel tudod kapcsolni a lámpát?"))
        assertEquals(true, isConfirmation("Turned on the light", "Can you turn on the lamp?"))
    }
}
