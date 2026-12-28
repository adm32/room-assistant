package com.example.ava.hub

import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.matching
import org.junit.Test
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class HubScreenRulesTest {
    private val installed = listOf(
        "a" to "Calculator", "b" to "Google Chrome", "c" to "Gallery", "d" to "Photo Gallery", "e" to "Settings"
    )

    @Test
    fun should_find_apps_by_their_names() =
        assertEquals(listOf("b", "c"), appsForHome(installed, null, listOf("Chrome", "gallery", "Missing")))

    @Test
    fun should_prefer_what_the_user_chose() {
        assertEquals(listOf("e"), appsForHome(installed, listOf("e", "uninstalled"), listOf("Chrome")))
        assertEquals(emptyList(), appsForHome(installed, emptyList(), listOf("Chrome")))
    }

    @Test
    fun should_show_some_apps_without_names() =
        assertEquals(installed.map { it.first }, appsForHome(installed, null, emptyList()))

    @Test
    fun should_get_darker_when_nobody_is_near() {
        assertEquals(HubLook.NORMAL, lookAfter(29.seconds, 23, isBusy = true, isDarkAtNight = true))
        assertEquals(HubLook.DARK, lookAfter(31.seconds, 23, isBusy = false, isDarkAtNight = true))
        assertEquals(HubLook.DARK, lookAfter(31.seconds, 6, isBusy = false, isDarkAtNight = true))
        assertEquals(HubLook.NORMAL, lookAfter(31.seconds, 7, isBusy = false, isDarkAtNight = true))
        assertEquals(HubLook.DARK, lookAfter(31.seconds, 15, isBusy = true, isDarkAtNight = false))
        assertEquals(HubLook.OUTLINE, lookAfter(31.seconds, 23, isBusy = false, isDarkAtNight = false))
        assertEquals(HubLook.DARK, lookAfter(31.seconds, 23, isBusy = true, isDarkAtNight = false))
        assertEquals(HubLook.DIM, lookAfter(11.minutes, 22, isBusy = false, isDarkAtNight = false))
    }

    @Test
    fun should_find_the_best_apps_first() {
        val apps = listOf("Tomaps", "Google Maps", "Clock", "Maps")
        assertEquals(listOf("Maps", "Google Maps", "Tomaps"), apps.matching(" maps") { it })
        assertEquals(apps, apps.matching("  ") { it })
    }

    @Test
    fun should_only_move_by_a_few_pixels() {
        val places = (0 until 24 * 60).map { placeAt(it) }
        assertTrue(places.all { it.x in -3f..3f && it.y in -4f..4f })
        assertEquals(63, places.distinct().size)
    }

    @Test
    fun should_write_the_date() {
        val time = LocalDateTime.of(2026, 12, 28, 9, 5).toHubTime("3°")
        assertEquals("9:05", time.time)
        assertEquals("Monday, December 28  ·  3°", time.date)
        assertEquals(listOf("T", "W", "T", "F", "S", "S", "M"), time.letters)
    }
}
