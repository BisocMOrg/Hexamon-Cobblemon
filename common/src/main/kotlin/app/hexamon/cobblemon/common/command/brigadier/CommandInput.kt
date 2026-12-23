package app.hexamon.cobblemon.common.command.brigadier

import app.hexamon.cobblemon.common.command.chat.ChatOutput
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack

internal class CommandInput(
    val context: RequestContext,
    val parsed: CommandContext<CommandSourceStack>,
    val catalog: CommandCatalog
) {
    val source get() = context.source
    val chat by lazy { ChatOutput(context, catalog) }
}
