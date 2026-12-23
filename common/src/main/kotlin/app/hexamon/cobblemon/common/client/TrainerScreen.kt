package app.hexamon.cobblemon.common.client

import app.hexamon.cobblemon.common.command.cqrs.RequestErrors
import app.hexamon.cobblemon.common.command.presentation.Page
import app.hexamon.cobblemon.common.network.TrainerAction
import app.hexamon.cobblemon.common.network.TrainerCodec
import app.hexamon.cobblemon.common.network.TrainerModel
import app.hexamon.cobblemon.common.network.TrainerRequest
import app.hexamon.cobblemon.common.network.TrainerSelection
import app.hexamon.cobblemon.common.network.TrainerView
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.Renderable
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import org.lwjgl.glfw.GLFW
import java.util.concurrent.TimeUnit
import app.hexamon.cobblemon.common.client.TrainerArt as Art

/** Escape returns from either picker to the Trainer tab. */
internal enum class Panel(
    val label: String
) {
    TRAINER("Trainer"),
    BINDINGS("Bindings"),
    STATUS("Status"),
    MODEL("AI model"),
    FORMAT("Battle format")
}

/**
 * The player can try a model, check the bindings list and come back without changing the NPC.
 * [view] holds the settings the server last sent. We draw the current [draft] over them and
 * send it only when the player clicks Save or Bind.
 */
class TrainerScreen private constructor(
    internal val view: TrainerView,
    private val send: (String) -> Unit,
    initial: Panel?
) : Screen(Component.literal("Hexamon")) {
    /** Changing tabs or receiving a new view dismisses the confirmation. */
    private sealed interface Confirmation {
        data object Remove : Confirmation

        data class Teleport(
            val row: Int
        ) : Confirmation
    }

    private val tabs: List<Panel> =
        buildList {
            if (view.target != null) add(Panel.TRAINER)
            if (view.bindings != null) add(Panel.BINDINGS)
            if (view.status != null) add(Panel.STATUS)
        }

    // A refresh can remove a tab if the player loses access to it.
    private var panel: Panel = initial?.takeIf { it in tabs } ?: tabs.firstOrNull() ?: Panel.TRAINER
    private val inPicker: Boolean get() = panel == Panel.MODEL || panel == Panel.FORMAT
    private var pickerPage: Int = 1
    private var confirmation: Confirmation? = null
    private val confirmingRemoval: Boolean get() = confirmation == Confirmation.Remove
    internal val teleportRow: Int? get() = (confirmation as? Confirmation.Teleport)?.row
    private val browser: BindingPanel? = view.bindings?.let { BindingPanel(this, it) }

    private var draft: TrainerSelection = view.target?.selection ?: TrainerSelection()
    private var notice: String = view.notice

    private var pendingAction: TrainerAction? = null
    private var sentAt: Long = 0L
    internal val waiting: Boolean get() = pendingAction != null

    private lateinit var box: Box
    private lateinit var stage: TrainerStage
    private var onPageDelta: ((Int) -> Unit)? = null

    override fun isPauseScreen(): Boolean = false

    /** Clear the old scroll handler on each rebuild so the wheel can't page a hidden list. */
    override fun init() {
        val panelWidth = (width - 12).coerceAtMost(440)
        box = Box((width - panelWidth) / 2, (height - 212) / 2, panelWidth, 212)
        onPageDelta = null
        addNavigation()

        when (panel) {
            Panel.TRAINER -> {
                stage = TrainerStage(box, view, draft)
                addTrainerControls()
            }
            Panel.BINDINGS -> browser?.init(box)
            Panel.STATUS -> drawStatusPanel(box)
            Panel.MODEL, Panel.FORMAT -> addPickerOptions()
        }
    }

    override fun renderBackground(
        g: GuiGraphics,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        super.renderBackground(g, mouseX, mouseY, partialTick)
        Art.drawFrame(g, box)

        when (panel) {
            Panel.TRAINER -> stage.draw(g, mouseX, mouseY)
            Panel.MODEL, Panel.FORMAT, Panel.STATUS -> {
                val title = if (inPicker) "Choose ${panel.label}" else panel.label
                g.label(title, box.x + 12, box.y + 47, box.w - 97, face = Art.display)
            }
            Panel.BINDINGS -> Unit // The search field occupies the title row.
        }

        if (view.target == null && panel == Panel.STATUS) {
            val text = notice.ifEmpty { "Aim at a trainer and run /hexamon to edit." }
            g.label(text, box.x + 10, box.y + 199, box.w - 20, if (view.error) Art.warning else Art.muted)
        }
    }

    private fun addNavigation() {
        val close = Box(box.end - 23, box.y + 5, 18, 20)
        button(close, "Close", ::onClose) { graphics, bounds, hovered ->
            val color = if (hovered) Art.accent else Art.muted
            graphics.label("×", bounds.x, bounds.center, bounds.w, color, Art.display, alignment = 0.5f)
        }

        // The wordmark and close button need room even at the smallest GUI width.
        val tabWidth = minOf(59, (box.w - 136) / tabs.size.coerceAtLeast(1))
        val firstTabX = box.end - 26 - tabs.size * tabWidth
        tabs.forEachIndexed { index, tab ->
            val area = Box(firstTabX + index * tabWidth, box.y, tabWidth, 31)
            button(area, tab.label, { navigate(tab) }) { graphics, bounds, hovered ->
                val active = panel == tab || (inPicker && tab == Panel.TRAINER)
                val color = if (active || hovered) Art.ink else Art.muted
                if (active) {
                    graphics.fill(bounds.x + 5, bounds.bottom - 2, bounds.end - 5, bounds.bottom, Art.accent)
                }
                graphics.label(tab.label, bounds.x, bounds.center, bounds.w, color, alignment = 0.5f)
            }
        }
    }

    private fun addTrainerControls() {
        val trainer = view.target ?: return
        val layout = stage.layout
        val model: TrainerModel? = stage.model
        val canPick = trainer.canBind && view.models.isNotEmpty()

        val modelName = model?.name ?: draft.model ?: view.defaults.model ?: "No model"
        pickerField(layout.modelField, modelName, canPick, Panel.MODEL)

        val format = view.formatName(draft.format ?: view.defaults.format)
        val formatName = if (draft.format == null) "$format · Server default" else format
        pickerField(layout.formatField, formatName, canPick && model?.ready == true, Panel.FORMAT)

        if (layout.searchDividerX != null) addSearchButtons(layout)
        addEditorFooter()
    }

    private fun addSearchButtons(layout: TrainerLayout) {
        val selectedMode = draft.search ?: view.defaults.search
        layout.modes.forEachIndexed { index, key ->
            val (label, credits) =
                when (key) {
                    "full" -> "Study" to "8 credits"
                    "light" -> "Light" to "3 credits"
                    else -> "Standard" to "1 credit"
                }

            val area = layout.searchButton(index)
            val action = { choose(draft.copy(search = key)) }
            val widget =
                button(area, label, action, view.target?.canBind == true) { graphics, bounds, hovered ->
                    TrainerControls.drawSearchChoice(graphics, bounds, label, selectedMode == key, hovered)
                }
            widget.tooltip = Tooltip.create(Component.literal("$label · $credits per decision"))
        }
    }

    private fun addEditorFooter() {
        val target = view.target ?: return
        val canRemove = target.explicit && target.canUnbind
        val removeLabel = if (target.hasClassBinding) "Restore class" else "Unbind"
        val primary = Box(box.end - 104, box.bottom - 31, 94, 24)
        val secondary = Box(primary.x - 89, primary.y, 84, primary.h)

        // Clicking Bind on unchanged class settings still creates an override for this NPC.
        val changed = !target.explicit || target.selection != draft
        val saveEnabled = changed && view.canSave(draft) && !waiting

        when {
            confirmingRemoval -> {
                simple(secondary, "Cancel") {
                    confirmation = null
                    rebuildWidgets()
                }
                simple(primary, "Confirm", true) { submit(TrainerAction.REMOVE) }
            }
            view.models.isEmpty() -> simple(primary, "Refresh") { submit(TrainerAction.REFRESH) }
            target.canBind -> {
                val label = if (target.explicit) "Save changes" else "Bind ${target.name}"
                simple(primary, label, true, saveEnabled) { submit(TrainerAction.SAVE) }
            }
        }
        if (canRemove && !confirmingRemoval) {
            simple(secondary, removeLabel) {
                confirmation = Confirmation.Remove
                rebuildWidgets()
            }
        }

        val noteWidth = (if (canRemove) secondary.x else primary.x) - box.x - 17
        val note = editorNote(removeLabel, target.canBind)
        paint { g ->
            val color = if ((view.error && notice.isNotEmpty()) || confirmingRemoval) Art.warning else Art.muted
            g.label(note, box.x + 11, primary.center, noteWidth, color)
        }
    }

    /** Register a drawing alongside the widgets so it appears in the same order as the controls. */
    internal fun paint(draw: (GuiGraphics) -> Unit) {
        addRenderableOnly(Renderable { g, _, _, _ -> draw(g) })
    }

    private fun editorNote(
        remove: String,
        canBind: Boolean
    ): String =
        when {
            waiting -> "Updating…"
            confirmingRemoval -> "$remove?"
            notice.isNotEmpty() -> notice
            view.models.isEmpty() -> "Catalog unavailable"
            !canBind -> "Read only"
            !view.canSave(draft) -> "Check model and format"
            (draft.search ?: view.defaults.search) == "full" -> "Study · 8 credits / turn"
            (draft.format ?: view.defaults.format) == "auto" -> "Auto needs a unique match"
            else -> "This NPC only"
        }

    /** Both pickers page through the catalog already in [view]. Only the bindings list fetches another page. */
    private fun addPickerOptions() {
        val modelPicker = panel == Panel.MODEL
        val choices = if (modelPicker) TrainerChoices.models(view, draft) else TrainerChoices.formats(view, draft)
        val page = Page.of(choices, pickerPage, CHOICES_PER_PAGE)
        pickerPage = page.number
        page.items.forEachIndexed { index, option ->
            val row = Box(box.x + 9, box.y + 60 + index * 23, box.w - 18, 22)
            val select = {
                val next =
                    if (modelPicker) {
                        view.changeModel(draft, option.id)
                    } else {
                        draft.copy(format = option.id)
                    }
                choose(next)
            }
            button(row, option.title, select, option.enabled) { g, area, hot -> option.draw(g, area, hot) }
        }
        simple(Box(box.x + 10, box.y + 181, 52, 21), "Back") { navigate(Panel.TRAINER) }
        pager(pickerPage, page.pages, box.y + 181) {
            pickerPage = it
            rebuildWidgets()
        }
    }

    /** Restore focus so the player can keep typing as search results arrive. */
    internal fun searchBox(
        input: EditBox,
        focus: Boolean
    ) {
        addRenderableWidget(input)
        if (focus) setInitialFocus(input)
    }

    /** Pass null to cancel the trip and show the same page of bindings. */
    internal fun reviewTeleport(row: Int?) {
        confirmation = row?.let { Confirmation.Teleport(it) }
        rebuildWidgets()
    }

    override fun tick() {
        // The server may already have saved the change. Reopen the editor to check before trying again.
        if (waiting && System.nanoTime() - sentAt >= REPLY_TIMEOUT) {
            closeWithNotice("No editor reply. Reopen /hexamon to check the current settings.")
            return
        }
        if (panel == Panel.BINDINGS) browser?.tick()
    }

    /** The buttons and mouse wheel both call [update] with a one-based page number. */
    internal fun pager(
        current: Int,
        pages: Int,
        y: Int,
        update: (Int) -> Unit
    ) {
        if (pages <= 1) return
        onPageDelta = { delta ->
            val next = (current + delta).coerceIn(1, pages)
            if (current != next) update(next)
        }
        simple(Box(box.end - 123, y, 24, 21), "<", enabled = current > 1) { update(current - 1) }
        simple(Box(box.end - 35, y, 24, 21), ">", enabled = current < pages) { update(current + 1) }
        paint { g ->
            g.label("$current / $pages", box.end - 99, y + 10, 64, Art.muted, Art.readout, 0.5f)
        }
    }

    private fun choose(value: TrainerSelection) {
        draft = value
        notice = ""
        navigate(Panel.TRAINER)
    }

    /** Keep the draft across tabs, but start each picker on its first page. */
    private fun navigate(next: Panel) {
        browser?.leave()
        panel = next
        confirmation = null
        pickerPage = 1
        rebuildWidgets()
    }

    /**
     * The server accepts one action per token. Ignore a second click while we wait for the reply.
     * Leave the search field in place so [BindingPanel.restore] can pick up any new keystrokes.
     */
    internal fun submit(
        action: TrainerAction,
        page: Int = view.bindings?.page ?: 1,
        query: String? = null,
        row: Int? = null
    ) {
        if (waiting) return
        pendingAction = action
        sentAt = System.nanoTime()
        val request =
            TrainerRequest(
                token = view.token,
                action = action,
                page = page,
                selection = draft.takeIf { action == TrainerAction.SAVE },
                query = query,
                row = row
            )
        RequestErrors.guard("editor.submit", { closeWithNotice("Editor request interrupted. Reopen /hexamon.") }) {
            send(TrainerCodec.encode(request))
            if (panel != Panel.BINDINGS) rebuildWidgets()
        }
    }

    override fun keyPressed(
        keyCode: Int,
        scanCode: Int,
        modifiers: Int
    ): Boolean {
        if (panel == Panel.BINDINGS && browser?.keyPressed(keyCode) == true) return true
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && (inPicker || confirmingRemoval)) {
            navigate(Panel.TRAINER)
            return true
        }
        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    override fun mouseScrolled(
        mouseX: Double,
        mouseY: Double,
        scrollX: Double,
        scrollY: Double
    ): Boolean {
        val changePage = onPageDelta ?: return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        if (scrollY != 0.0) changePage(if (scrollY < 0) 1 else -1)
        return true
    }

    private fun pickerField(
        area: Box,
        value: String,
        enabled: Boolean,
        destination: Panel
    ) {
        button(area, value, { navigate(destination) }, enabled) { graphics, bounds, hovered ->
            TrainerControls.drawPicker(graphics, bounds, value, enabled, hovered, isModel = destination == Panel.MODEL)
        }
    }

    /** Callers can replace the automatic tooltip with a description of the action. */
    internal fun simple(
        area: Box,
        label: String,
        primary: Boolean = false,
        enabled: Boolean = true,
        action: () -> Unit
    ): StageButton =
        button(area, label, action, enabled) { graphics, bounds, hovered ->
            TrainerControls.drawAction(graphics, bounds, label, primary, enabled, hovered)
        }

    private fun button(
        area: Box,
        label: String,
        action: () -> Unit,
        enabled: Boolean = true,
        paint: (GuiGraphics, Box, Boolean) -> Unit
    ): StageButton {
        val widget = StageButton(label, area, paint, action)
        widget.active = enabled
        if (font.width(label) > area.w - 6 &&
            label.length > 8
        ) {
            widget.tooltip = Tooltip.create(Component.literal(label))
        }
        return addRenderableWidget(widget)
    }

    /**
     * Refresh on the Trainer tab reloads the saved settings. A search on the Bindings tab also
     * refreshes the view, but it shouldn't erase a draft for the same trainer. Keep that draft
     * only if the target and defaults still match and the selection is still valid.
     */
    private fun restoreAfterRefresh(previous: TrainerScreen) {
        previous.browser?.let { browser?.restore(it) }
        if (previous.panel == Panel.TRAINER) return
        if (previous.view.target != view.target || previous.view.defaults != view.defaults) return
        if (view.canSave(previous.draft)) draft = previous.draft
    }

    companion object {
        private const val CHOICES_PER_PAGE: Int = 5
        private val REPLY_TIMEOUT: Long = TimeUnit.SECONDS.toNanos(15)

        private fun closeWithNotice(message: String) {
            val client = Minecraft.getInstance()
            if (client.screen is TrainerScreen) client.setScreen(null)
            client.player?.displayClientMessage(Component.literal(message), false)
        }

        /**
         * Both loaders deliver new views and replies here. A reply for a screen the player has
         * already closed or replaced can arrive late. Check [TrainerView.acceptsPending] before
         * letting it open a trainer, close the editor after a teleport or replace the current draft.
         */
        fun receive(
            json: String,
            send: (String) -> Unit
        ) {
            val client = Minecraft.getInstance()
            val previous: TrainerScreen? = client.screen as? TrainerScreen
            RequestErrors.guard("editor.receive", { closeWithNotice("Editor unavailable. Use /hexamon help.") }) {
                val view = TrainerCodec.view(json)
                val pendingToken: String? = previous?.takeIf { it.waiting }?.view?.token
                if (!view.acceptsPending(pendingToken)) return@guard
                if (view.terminal) {
                    closeWithNotice(view.notice)
                    return@guard
                }
                if (previous?.pendingAction == TrainerAction.TELEPORT && !view.error) {
                    client.setScreen(null)
                    return@guard
                }
                val managed = previous?.pendingAction == TrainerAction.MANAGE && !view.error && view.target != null
                val initialPanel = if (managed) Panel.TRAINER else previous?.panel
                val screen = TrainerScreen(view, send, initialPanel)
                if (previous?.pendingAction == TrainerAction.REFRESH) screen.restoreAfterRefresh(previous)
                client.setScreen(screen)
            }
        }
    }
}
