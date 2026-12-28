package com.example.ava.hub

import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HubStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun json(text: String) = hubJson.parseToJsonElement(text).jsonObject
    private fun picture(what: String, name: String, vararg data: Byte) =
        json("""{"$what": {"name": "$name", "data": "${Base64.getEncoder().encodeToString(data)}"}}""")

    @Test
    fun should_only_replace_what_was_sent() {
        val store = HubStore(folder.root)
        store.receive(json("""{"widgets": ["home"], "things": [{"id": "light.a", "name": "Lamp", "isOn": true}]}"""))
        store.receive(json("""{"isBusy": true, "something": "new"}"""))
        assertEquals(listOf("home"), store.state.value.widgets)
        assertEquals("Lamp", store.state.value.things.single().name)
        assertEquals(true, store.state.value.isBusy)
    }

    @Test
    fun should_ignore_what_it_cannot_read() {
        val store = HubStore(folder.root)
        store.receive(json("""{"widgets": ["home"]}"""))
        store.receive(json("""{"widgets": {"no": "list"}}"""))
        assertEquals(listOf("home"), store.state.value.widgets)
    }

    @Test
    fun should_remember_everything_after_a_restart() {
        HubStore(folder.root).apply {
            receive(json("""{"apps": ["Music"]}"""))
            receive(picture("wallpaper", "a1", 1, 2))
            receive(picture("wallpaper", "b2", 3, 4))
            save()
        }
        val store = HubStore(folder.root).apply { load() }
        assertEquals(listOf("Music"), store.state.value.apps)
        assertEquals("b2", store.wallpaper.value?.name)
        assertContentEquals(byteArrayOf(3, 4), store.wallpaper.value?.data)
        assertEquals(setOf("state.json", "wallpaper-b2.jpg"), folder.root.list()?.toSet())
    }

    @Test
    fun should_not_take_a_name_that_leads_somewhere_else() {
        val store = HubStore(folder.root)
        store.receive(picture("wallpaper", "../../evil", 1))
        assertNull(store.wallpaper.value)
    }
}
