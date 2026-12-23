package app.hexamon.cobblemon.common.client

import app.hexamon.cobblemon.common.network.BindingPage
import app.hexamon.cobblemon.common.network.TrainerAction
import app.hexamon.cobblemon.common.network.TrainerCodec
import app.hexamon.cobblemon.common.network.TrainerRow
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import org.lwjgl.glfw.GLFW
import app.hexamon.cobblemon.common.client.TrainerArt as Art

private const val SEARCH_DELAY_NANOS = 250_000_000L
private const val ROW_HEIGHT = 30
private const val ACTIONS_WIDTH = 115

/**
 * While a new search is pending, the rows still belong to the previous query. We wait for
 * matching results before letting a click on Manage or Teleport send a row number.
 */
internal class BindingPanel(
    private val screen: TrainerScreen,
    private val data: BindingPage
) {
    private var input: EditBox? = null
    private var typedQuery: String = data.query
    private var cursor: Int = typedQuery.length
    private var refocus: Boolean = false
    private var lastEditNanos: Long = 0L
    private val rowsReady: Boolean get() = typedQuery == data.query && !screen.waiting

    /**
     * A player can finish typing "Ranger" while the server is looking up "Ran". When that reply
     * arrives, keep the newer text, cursor and edit time so [tick] can search for "Ranger".
     */
    fun restore(previous: BindingPanel) {
        val field = previous.input ?: return
        typedQuery = field.value
        refocus = field.isFocused
        cursor = field.cursorPosition
        lastEditNanos = previous.lastEditNanos
    }

    /** Switching tabs discards any search text the player hasn't sent yet. */
    fun leave() {
        input = null
        typedQuery = data.query
        refocus = false
        cursor = typedQuery.length
    }

    fun init(box: Box) {
        val rowToConfirm: Int? = screen.teleportRow
        if (rowToConfirm != null) {
            confirm(box, rowToConfirm)
            return
        }
        searchBar(box)
        results(box)
        footer(box)
    }

    private fun results(box: Box) {
        if (data.rows.isEmpty()) {
            screen.paint { g ->
                val label = if (data.query.isBlank()) "No bindings yet" else "No matching trainers or classes"
                g.label(label, box.x, box.y + 115, box.w, Art.muted, alignment = 0.5f)
            }
            return
        }
        data.rows.forEachIndexed { index, row ->
            val area = Box(box.x + 10, box.y + 62 + ROW_HEIGHT * index, box.w - 20, ROW_HEIGHT)
            drawRow(area, row)
            if (row.uuid != null) rowActions(area, index, row)
        }
    }

    private fun footer(box: Box) {
        screen.pager(data.page, data.pages, box.y + 184) { if (rowsReady) screen.submit(TrainerAction.REFRESH, it) }
        val noteWidth = box.w - if (data.pages > 1) 145 else 22
        screen.paint { g ->
            val note =
                when {
                    !rowsReady -> "Searching…"
                    screen.view.notice.isNotBlank() -> screen.view.notice
                    data.total == 1 -> "1 result"
                    else -> "${data.total} results"
                }
            val color = if (screen.view.error) Art.warning else Art.muted
            g.label(note, box.x + 11, box.bottom - 17, noteWidth, color)
        }
    }

    /** Set the initial text before the listener, or rebuilding the field restarts the search delay. */
    private fun searchField(frame: Box): EditBox {
        val hint = Component.literal("Search name, model, class or UUID")
        val edit = EditBox(Minecraft.getInstance().font, frame.x + 17, frame.y + 6, frame.w - 40, 12, hint)
        edit.setMaxLength(TrainerCodec.QUERY_LIMIT)
        edit.setBordered(false)
        edit.setTextColor(Art.ink)
        edit.setHint(hint.copy().withStyle { it.withFont(Art.ui).withColor(0x989DA7) })
        edit.value = typedQuery
        edit.moveCursorTo(cursor.coerceIn(0, typedQuery.length), false)
        edit.setResponder {
            typedQuery = it
            cursor = edit.cursorPosition
            lastEditNanos = System.nanoTime()
        }
        return edit
    }

    private fun searchBar(box: Box) {
        val frame = Box(box.x + 10, box.y + 37, box.w - 84, 20)
        val edit = searchField(frame)
        screen.paint { g ->
            frame.fill(g, Art.hall)
            frame.outline(g, if (edit.isFocused) Art.accent else Art.edge)
            g.renderOutline(frame.x + 5, frame.y + 6, 6, 6, Art.muted)
            for (i in 0..2) g.fill(frame.x + 10 + i, frame.y + 11 + i, frame.x + 12 + i, frame.y + 12 + i, Art.muted)
        }
        input = edit
        screen.searchBox(edit, refocus)
        screen
            .simple(Box(frame.end - 19, frame.y + 2, 17, 16), "×") {
                edit.value = ""
                screen.setFocused(edit)
                runSearch()
            }.tooltip = Tooltip.create(Component.literal("Clear search"))
        screen.simple(Box(frame.end + 5, frame.y, 59, 20), "Refresh") {
            val page = if (typedQuery == data.query) data.page else 1
            screen.submit(TrainerAction.REFRESH, page, typedQuery)
        }
    }

    /** Keep model names aligned with the NPC rows even though class rows have no buttons. */
    private fun drawRow(
        area: Box,
        row: TrainerRow
    ) {
        val contentWidth = area.w - ACTIONS_WIDTH
        val nameWidth = contentWidth * 45 / 100
        val portraitSpace = if (area.w >= 350) 24 else 0
        val modelX = area.x + nameWidth + portraitSpace
        val modelWidth = contentWidth - nameWidth - portraitSpace - 5
        val detail = if (row.uuid != null) "NPC  /  ${row.detail}" else row.detail
        val location =
            when {
                row.uuid == null -> "Class binding"
                row.unloaded -> "Not located"
                else -> row.location ?: "Location hidden"
            }
        screen.paint { g ->
            g.fill(area.x, area.y, area.end, area.y + 1, Art.line)
            g.label(row.label, area.x + 3, area.y + 10, nameWidth - 7)
            g.label(detail, area.x + 3, area.y + 21, nameWidth - 7, Art.subtle, Art.readout)
            if (portraitSpace > 0) Art.portrait(g, row.portrait, area.x + nameWidth, area.y + 5, 20)
            g.label(row.value, modelX, area.y + 10, modelWidth, Art.ink)
            g.label(location, modelX, area.y + 21, modelWidth, Art.muted, Art.readout)
        }
    }

    /** Manage can use a saved binding while the NPC is unloaded. Teleport needs a live location. */
    private fun rowActions(
        area: Box,
        index: Int,
        row: TrainerRow
    ) {
        val manageArea = Box(area.end - ACTIONS_WIDTH, area.y + 5, 54, 20)
        val teleportArea = Box(area.end - 57, area.y + 5, 57, 20)
        val manage =
            screen.simple(manageArea, "Manage", primary = true, enabled = row.manage) {
                if (rowsReady) screen.submit(TrainerAction.MANAGE, row = index)
            }
        manage.tooltip = Tooltip.create(Component.literal("View ${row.label} · ${row.detail}"))
        val visit =
            screen.simple(teleportArea, "Teleport", enabled = row.teleport) {
                if (rowsReady) screen.reviewTeleport(index)
            }
        val tip =
            row.location ?: if (row.unloaded) {
                "Trainer not found. Load the area and refresh. The trainer may have despawned or been removed."
            } else {
                "Requires teleport permission"
            }
        visit.tooltip = Tooltip.create(Component.literal(tip))
    }

    /**
     * The trainer may have moved since this page loaded. Confirm sends the row number so the server
     * can look up the trainer again and choose a safe landing spot.
     */
    private fun confirm(
        box: Box,
        index: Int
    ) {
        val row = data.rows[index]
        screen.paint { g ->
            val x = box.x + 12
            val width = box.w - 24
            g.label("TELEPORT TO TRAINER", x, box.y + 65, width, Art.accent, Art.readout, 0.5f)
            g.label(row.label, x, box.y + 88, width, Art.ink, Art.display, 0.5f)
            g.label(row.location.orEmpty(), x, box.y + 106, width, Art.muted, Art.ui, 0.5f)
            g.label("Move to a safe spot nearby?", x, box.y + 128, width, Art.ink, Art.ui, 0.5f)
        }
        val mid = box.x + box.w / 2
        screen.simple(Box(mid - 88, box.y + 150, 84, 24), "Cancel") { screen.reviewTeleport(null) }
        screen.simple(Box(mid + 4, box.y + 150, 84, 24), "Confirm", true) {
            screen.submit(TrainerAction.TELEPORT, row = index)
        }
    }

    fun keyPressed(key: Int): Boolean {
        if (screen.teleportRow != null) {
            val escape = key == GLFW.GLFW_KEY_ESCAPE
            if (escape) screen.reviewTeleport(null)
            return escape
        }
        val edit = input ?: return false
        if (key == GLFW.GLFW_KEY_F && Screen.hasControlDown()) {
            screen.setFocused(edit)
            edit.moveCursorToEnd(false)
            edit.setHighlightPos(0)
            return true
        }
        if (edit.isFocused && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            runSearch()
            return true
        }
        return false
    }

    /** Enter and Clear skip the typing delay but still go through [runSearch]. */
    fun tick() {
        if (System.nanoTime() - lastEditNanos >= SEARCH_DELAY_NANOS) runSearch()
    }

    private fun runSearch() {
        if (screen.teleportRow == null && typedQuery != data.query && !screen.waiting) {
            screen.submit(TrainerAction.REFRESH, 1, typedQuery)
        }
    }
}
