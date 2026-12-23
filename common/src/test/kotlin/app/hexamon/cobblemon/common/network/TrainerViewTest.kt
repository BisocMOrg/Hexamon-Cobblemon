package app.hexamon.cobblemon.common.network

import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.SearchMode
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrainerViewTest {
    private val first =
        TrainerModel(
            id = "first",
            name = "First",
            descriptor = "Doubles",
            portrait = "balance",
            available = true,
            formats = listOf("doubles", "singles"),
            modes = listOf(SearchMode.OFF.key, SearchMode.FULL.key)
        )
    private val second = first.copy(id = "second", name = "Second", formats = listOf("singles"))
    private val target =
        TrainerTarget(
            id = 42,
            uuid = "11027373-a0e3-4d29-a218-7111ae80d609",
            name = "Renée",
            source = "Class",
            selection = TrainerSelection(),
            explicit = false,
            canBind = true,
            canUnbind = false,
            hasClassBinding = true
        )
    private val view =
        TrainerView(
            token = "22e6f932-9adf-4497-aa26-6961e9e83d73",
            target = target,
            models = listOf(first, second),
            formats = mapOf("doubles" to "Doubles", "singles" to "Singles"),
            defaults = TrainerSelection(first.id, "doubles", SearchMode.FULL.key),
            bindings = BindingPage(listOf(TrainerRow("Class", "Ace", "First")), page = 1, pages = 2),
            status = listOf(TrainerRow("Sessions", "2"))
        )

    @Test
    fun `stale replies cannot reopen a closed editor or close a replacement screen`() {
        assertTrue(view.acceptsPending(null))
        val response = TrainerCodec.view(TrainerCodec.encode(view.copy(token = "next", replyTo = view.token)))
        val terminal = TrainerCodec.view(TrainerCodec.closeNotice("Expired", view.token))
        for (reply in listOf(response, terminal)) {
            assertTrue(reply.acceptsPending(view.token))
            assertFalse(reply.acceptsPending(null))
            assertFalse(reply.acceptsPending("another-screen"))
        }
    }

    @Test
    fun `switching models clears explicit paid search even when both support it`() {
        val original = TrainerSelection(first.id, "singles", SearchMode.FULL.key)
        val changed = view.changeModel(original, second.id)

        assertEquals(TrainerSelection(second.id, "singles", SearchMode.OFF.key), changed)
        assertTrue(view.canSave(changed))
    }

    @Test
    fun `switching models clears inherited cost and replaces incompatible formats with auto`() {
        val changed = view.changeModel(TrainerSelection(), second.id)

        assertEquals(TrainerSelection(second.id, NpcBinding.AUTO_FORMAT, SearchMode.OFF.key), changed)
        assertTrue(view.canSave(changed))
        assertEquals(changed, view.changeModel(TrainerSelection(format = "doubles"), second.id))
    }

    @Test
    fun `returning to the default model keeps a compatible inherited format dynamic`() {
        val changed = view.changeModel(TrainerSelection(model = second.id), null)

        assertEquals(TrainerSelection(search = SearchMode.OFF.key), changed)
        assertTrue(view.canSave(changed))
    }

    @Test
    fun `save checks the effective defaults and accepts valid overrides`() {
        assertTrue(view.canSave(TrainerSelection()))
        assertTrue(view.canSave(TrainerSelection(model = "FIRST")))
        assertFalse(view.canSave(TrainerSelection(model = second.id)))
        assertTrue(view.canSave(TrainerSelection(model = second.id, format = "singles")))
        assertFalse(view.canSave(TrainerSelection(format = "unsupported")))
        assertFalse(view.canSave(TrainerSelection(search = SearchMode.LIGHT.key)))
        assertFalse(view.canSave(TrainerSelection(model = "unknown")))
    }

    @Test
    fun `format validation and labels use the same case insensitive ids as the server`() {
        val selection = TrainerSelection(format = "SINGLES")
        assertEquals("Singles", view.formatName(selection.format))
        assertTrue(view.canSave(selection))
        assertTrue(view.canSave(TrainerSelection(format = "Auto")))
        assertEquals("SINGLES", view.changeModel(selection, second.id).format)

        val inherited = view.copy(defaults = view.defaults.copy(format = "SINGLES"))
        assertTrue(inherited.canSave(TrainerSelection(model = second.id)))
        assertNull(inherited.changeModel(TrainerSelection(), second.id).format)
    }

    @Test
    fun `save requires a bindable target and an available model with at least one format`() {
        val selection = TrainerSelection(format = NpcBinding.AUTO_FORMAT)
        assertFalse(view.copy(target = null).canSave(selection))
        assertFalse(view.copy(target = target.copy(canBind = false)).canSave(selection))
        assertFalse(view.copy(models = emptyList()).canSave(selection))
        assertFalse(view.copy(models = listOf(first.copy(available = false))).canSave(selection))
        assertFalse(view.copy(models = listOf(first.copy(formats = emptyList()))).canSave(selection))
        assertFalse(view.copy(models = listOf(first.copy(modes = emptyList()))).canSave(selection))
    }

    @Test
    fun `view round trip preserves nested data and absent permission-gated sections`() {
        val restricted =
            view.copy(target = null, bindings = null, status = null, notice = "No NPC in range", error = true)

        assertEquals(view, TrainerCodec.view(TrainerCodec.encode(view)))
        assertEquals(restricted, TrainerCodec.view(TrainerCodec.encode(restricted)))
    }

    @Test
    fun `request round trip keeps default selections and omits target data`() {
        for (action in TrainerAction.entries) {
            val selection = if (action == TrainerAction.SAVE) TrainerSelection(format = "singles") else null
            val request = TrainerRequest(view.token, action, page = 2, selection = selection)
            val json = TrainerCodec.encode(request)

            assertEquals(request, TrainerCodec.request(json))
            val keys = JsonParser.parseString(json).asJsonObject.keySet()
            assertTrue(keys.all { it in setOf("token", "action", "page", "selection") })
        }
    }

    @Test
    fun `a failed snapshot closes with a bounded notice and no reusable token`() {
        val reason = "Cannot load the editor. ".repeat(1000)
        val payload = TrainerCodec.closeNotice(reason)
        assertTrue(payload.length <= TrainerPayload.MAX_CHARS)
        val terminal = TrainerCodec.view(payload)
        assertTrue(terminal.terminal)
        assertTrue(terminal.token.isEmpty())
        assertTrue(terminal.notice.isNotBlank())
        assertNull(terminal.target)
        assertNull(terminal.bindings)
        assertTrue(terminal.models.isEmpty())
        assertFalse(view.copy(error = true).terminal)
    }

    @Test
    fun `malformed status rows are rejected before the next render`() {
        val broken = JsonParser.parseString(TrainerCodec.encode(view)).asJsonObject
        broken.getAsJsonArray("status")[0].asJsonObject.remove("label")
        assertThrows(IllegalArgumentException::class.java) { TrainerCodec.view(broken.toString()) }
    }

    @Test
    fun `malformed requests and unknown or missing actions are rejected`() {
        val token = view.token
        assertNull(TrainerCodec.request("{"))
        assertNull(TrainerCodec.request("null"))
        assertNull(TrainerCodec.request("""{"token":"$token","page":1}"""))
        assertNull(TrainerCodec.request("""{"token":"$token","action":null,"page":1}"""))
        assertNull(TrainerCodec.request("""{"token":"$token","action":"OTHER","page":1}"""))
        assertNull(TrainerCodec.request("""{"token":"$token","action":{},"page":1}"""))
        assertNull(TrainerCodec.request("""{"token":"$token","action":"REFRESH","page":0}"""))
    }

    @Test
    fun `missing null and blank request tokens are rejected`() {
        assertNull(TrainerCodec.request("""{"action":"REFRESH","page":1}"""))
        assertNull(TrainerCodec.request("""{"token":null,"action":"REFRESH","page":1}"""))
        assertNull(TrainerCodec.request("""{"token":"","action":"REFRESH","page":1}"""))
        assertNull(TrainerCodec.request("""{"token":"   ","action":"REFRESH","page":1}"""))
    }

    @Test
    fun `queries are bounded and travel references a page row without coordinates`() {
        val query = "x".repeat(TrainerCodec.QUERY_LIMIT)
        val filter = TrainerRequest(view.token, TrainerAction.REFRESH, 1, query = query)
        assertEquals(filter, TrainerCodec.request(TrainerCodec.encode(filter)))
        assertNull(TrainerCodec.request(TrainerCodec.encode(filter.copy(query = query + "x"))))
        val trip = TrainerRequest(view.token, TrainerAction.TELEPORT, 2, row = 1)
        val payload = TrainerCodec.encode(trip)
        assertEquals(trip, TrainerCodec.request(payload))
        assertEquals(setOf("token", "action", "page", "row"), JsonParser.parseString(payload).asJsonObject.keySet())
    }

    @Test
    fun `request limit is enforced even when the excess is valid JSON whitespace`() {
        val request = TrainerRequest(view.token, TrainerAction.REFRESH, page = 1)
        val atLimit = TrainerCodec.encode(request).padEnd(1024)
        assertEquals(request, TrainerCodec.request(atLimit))
        assertNull(TrainerCodec.request("$atLimit "))
    }
}
