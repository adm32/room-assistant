package com.example.ava

import com.example.ava.esphome.voiceassistant.isConfirmation
import com.example.ava.esphome.voiceassistant.isErrorReport
import org.junit.Test
import kotlin.test.assertEquals

class ConfirmationTest {
    @Test
    fun should_recognize_error_reports() {
        listOf(
            "Sorry, I had a problem talking to Google Generative AI: 503 UNAVAILABLE. {'error': {'code': 503}}",
            "Sorry, I had a problem getting a response from Google Generative AI.",
            "Error: 429 RESOURCE_EXHAUSTED"
        ).forEach { assertEquals(true, isErrorReport(it), it) }
        listOf(
            "", "OK.", "Sajnálom, ezt nem értettem.", "Hiba történt a lámpával.", "503 forint.",
            "A 404 egy hibakód, azt jelenti, hogy az oldal nem található.", "The bus 500 leaves at 5."
        ).forEach { assertEquals(false, isErrorReport(it), it) }
    }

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
        assertEquals(false, isConfirmation("A lámpa bekapcsolva", "Gemini, mi a helyzet a lámpával?"))
        assertEquals(false, isConfirmation("A lámpa bekapcsolva", "Ge mini mi a helyzet a lámpával"))
        assertEquals(true, isConfirmation("Felkapcsoltam a lámpát.", "Gemini kapcsold fel a lámpát"))
        assertEquals(true, isConfirmation("Felkapcsoltam a lámpát.", "Fel tudod kapcsolni a lámpát?"))
        assertEquals(true, isConfirmation("Turned on the light", "Can you turn on the lamp?"))
    }
}
