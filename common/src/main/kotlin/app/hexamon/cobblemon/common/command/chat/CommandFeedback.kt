package app.hexamon.cobblemon.common.command.chat

import app.hexamon.cobblemon.common.command.chat.ChatText.CRITICAL
import app.hexamon.cobblemon.common.command.chat.ChatText.MUTED
import app.hexamon.cobblemon.common.command.chat.ChatText.SEPARATOR
import app.hexamon.cobblemon.common.command.chat.ChatText.description
import app.hexamon.cobblemon.common.command.chat.ChatText.heading
import app.hexamon.cobblemon.common.command.chat.ChatText.inlineDetail
import app.hexamon.cobblemon.common.command.chat.ChatText.text
import app.hexamon.cobblemon.common.command.chat.ChatText.withTooltip
import app.hexamon.cobblemon.common.command.presentation.BindingLabels
import app.hexamon.cobblemon.common.command.presentation.DisplayText
import app.hexamon.cobblemon.core.domain.NpcBinding
import com.mojang.brigadier.Command
import net.minecraft.commands.CommandSourceStack

/** Minecraft can broadcast successful changes to other operators. Only the sender sees warnings and errors. */
internal object CommandFeedback {
    /** Hovering over the confirmation reveals the full trainer name and the settings that took effect. */
    fun confirmBound(
        source: CommandSourceStack,
        target: String,
        binding: NpcBinding
    ): Int {
        val settings = BindingLabels().forBinding(binding)
        val detail = description(settings, binding)
        val message =
            if (source.isPlayer) {
                heading("Bound ${DisplayText.label(target, 16)}")
                    .append(text(SEPARATOR + DisplayText.label(settings.name, 14), MUTED))
                    .withTooltip("$target\n$detail")
            } else {
                heading("Bound $target$SEPARATOR${inlineDetail(detail)}")
            }
        source.sendSuccess({ message }, true)
        return Command.SINGLE_SUCCESS
    }

    fun confirm(
        source: CommandSourceStack,
        message: String
    ): Int {
        source.sendSuccess({ heading(message) }, true)
        return Command.SINGLE_SUCCESS
    }

    fun warn(
        source: CommandSourceStack,
        message: String
    ) = source.sendSuccess({ heading(message, CRITICAL) }, false)

    /** Returns zero so a command block can tell the action failed. */
    fun fail(
        source: CommandSourceStack,
        message: String
    ): Int {
        source.sendFailure(heading(message, CRITICAL))
        return 0
    }
}
