package app.hexamon.cobblemon.common.command.chat

import app.hexamon.cobblemon.common.command.brigadier.CommandRegistration
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.routes.TrainerArgument.Companion.classTarget
import app.hexamon.cobblemon.common.command.brigadier.routes.TrainerArgument.Companion.entityTarget
import app.hexamon.cobblemon.common.command.chat.ChatText.MUTED
import app.hexamon.cobblemon.common.command.chat.ChatText.heading
import app.hexamon.cobblemon.common.command.chat.ChatText.text
import net.minecraft.network.chat.ClickEvent

/**
 * Draws the rows returned by the help query. The trainer row also depends on what the player is looking at
 * when they open the menu.
 */
internal fun ChatOutput.showMenu(entries: List<CommandRegistration>) {
    line(heading("Commands"))
    for ((group, row) in entries.groupBy { it.definition.group }) {
        if (group == MenuGroup.TRAINER) {
            showTargetLinks(row)
        } else {
            links(row.map { link(it.definition.label, it) })
        }
    }
}

/** If there's no trainer under the crosshair, offer a class command and let the player fill in the ID. */
private fun ChatOutput.showTargetLinks(row: List<CommandRegistration>) {
    val npc = targetedNpc()
    if (interactive && npc == null) line(text("Look at a trainer and run /hexamon.", MUTED))
    if (npc != null) line(text(label(npc.name.string)))
    val target = npc?.let { entityTarget(it.uuid) } ?: if (interactive) classTarget() else "<target>"
    val labelSuffix = if (npc == null) " class" else ""
    val actions =
        row.map { entry ->
            link(entry.definition.label + labelSuffix, entry, arguments = target, complete = npc != null)
        }
    links(actions)
    if (!interactive) line(text("Targets   entity <selector>  /  class <npc_class>", MUTED))
}

/** `info` can run on click. `info class ` still needs a class ID. */
internal fun CommandRegistration.clickAction(complete: Boolean): ClickEvent.Action =
    if (definition.runOnClick && complete) ClickEvent.Action.RUN_COMMAND else ClickEvent.Action.SUGGEST_COMMAND
