package app.hexamon.cobblemon.common.command.chat

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.binding.NpcTargetResolver
import app.hexamon.cobblemon.common.command.brigadier.CommandCatalog
import app.hexamon.cobblemon.common.command.brigadier.CommandRegistration
import app.hexamon.cobblemon.common.command.chat.ChatText.ACCENT
import app.hexamon.cobblemon.common.command.chat.ChatText.MUTED
import app.hexamon.cobblemon.common.command.chat.ChatText.SEPARATOR
import app.hexamon.cobblemon.common.command.chat.ChatText.heading
import app.hexamon.cobblemon.common.command.chat.ChatText.inlineDetail
import app.hexamon.cobblemon.common.command.chat.ChatText.text
import app.hexamon.cobblemon.common.command.chat.ChatText.withTooltip
import app.hexamon.cobblemon.common.command.cqrs.Request
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.queries.HelpQuery
import app.hexamon.cobblemon.common.command.presentation.DisplayText
import app.hexamon.cobblemon.common.command.presentation.Page
import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent

/**
 * Builds a page for one sender. Players can click commands and hover over values. The console gets the
 * command and its details as plain text.
 */
internal class ChatOutput(
    val context: RequestContext,
    private val catalog: CommandCatalog
) {
    private val source = context.source
    val interactive: Boolean = source.isPlayer

    fun destination(request: Class<out Request<*>>): CommandRegistration = catalog.destination(request)

    fun visible(destination: CommandRegistration): Boolean = destination.access.allows(interactive, context::allowed)

    /** Returns null if the player can't see a trainer within reach or the command came from the console. */
    fun targetedNpc(): NPCEntity? {
        val player = source.player ?: return null
        val reach = HexamonCobblemon.currentConfig().defaults.raycastReachBlocks
        return NpcTargetResolver.findLookedAtNpc(player, reach)
    }

    fun label(
        value: String,
        limit: Int = DisplayText.LABEL_LIMIT
    ): String = if (interactive) DisplayText.label(value, limit) else value

    fun line(
        message: MutableComponent,
        detail: String = ""
    ) {
        val rendered =
            when {
                detail.isBlank() -> message
                interactive -> message.withTooltip(detail)
                else -> message.append(text(SEPARATOR + inlineDetail(detail), MUTED))
            }
        source.sendSuccess({ rendered }, false)
    }

    /**
     * Returns null if the sender can't use [destination]. Pass the full UUID or class ID in [arguments],
     * even when the name in [label] is shortened.
     *
     * If the player still has to fill something in, set [complete] to false. Clicking the link will put the
     * command in their chat box.
     */
    fun link(
        label: String,
        destination: CommandRegistration,
        arguments: String = "",
        detail: String = "",
        complete: Boolean = true
    ): Component? {
        if (!visible(destination)) return null
        val command = destination.commandText(arguments)
        if (!interactive) return text(command.trimEnd())

        val clickAction = destination.clickAction(complete)
        val suggest = clickAction == ClickEvent.Action.SUGGEST_COMMAND
        val hint = if (suggest) "Fill in chat to review\n$command" else command
        val preview = if (detail.isBlank()) hint else "$detail\n\n$hint"
        val click = ClickEvent(clickAction, command)
        return text(label, ACCENT).withTooltip(preview).withStyle { it.withUnderlined(true).withClickEvent(click) }
    }

    fun links(vararg actions: Component?) = links(actions.asList())

    /** A row disappears if the sender can't use any of its links. */
    fun links(actions: List<Component?>) {
        val visibleActions = actions.filterNotNull()
        if (visibleActions.isEmpty()) return
        val row = Component.empty()
        visibleActions.forEachIndexed { index, item ->
            if (index > 0) row.append(text("    ", MUTED))
            row.append(item)
        }
        line(row)
    }

    fun menu(): Component? = if (interactive) link("Menu", destination(HelpQuery::class.java)) else null

    /** Only the name is clickable. Hovering over the value shows [detail] without the command preview. */
    fun entryRow(
        title: Component,
        value: String,
        detail: String,
        color: Int = MUTED
    ) {
        val row = Component.empty().append(title).append(text(SEPARATOR + label(value, 20), color))
        line(row, detail)
    }

    /**
     * Renders the requested page, starting at 1. Clicking Next runs the command again, so the results can
     * change between pages.
     */
    fun <T> showPage(
        title: String,
        destination: CommandRegistration,
        requested: Int,
        rows: List<T>,
        render: (T) -> Unit
    ) {
        val page = Page.of(rows, requested, PAGE_SIZE)
        line(heading(title).append(text("   ${rows.size}", MUTED)))
        if (rows.isEmpty()) line(text("No ${title.lowercase()} yet.", MUTED))
        page.items.forEach(render)
        links(
            if (page.number > 1) link("Previous", destination, arguments = (page.number - 1).toString()) else null,
            if (page.pages > 1) text("${page.number} / ${page.pages}", MUTED) else null,
            if (page.number < page.pages) link("Next", destination, arguments = (page.number + 1).toString()) else null,
            menu()
        )
    }

    private companion object {
        const val PAGE_SIZE = 5
    }
}
