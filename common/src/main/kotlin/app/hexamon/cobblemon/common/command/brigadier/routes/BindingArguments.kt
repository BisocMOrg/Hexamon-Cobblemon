package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.core.domain.NpcBinding
import com.mojang.brigadier.arguments.StringArgumentType.getString
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack

internal object BindingArguments {
    const val MODEL = "model"
    const val FORMAT = "format"
    const val SEARCH = "search"

    fun modelId(parsed: CommandContext<CommandSourceStack>): String = getString(parsed, MODEL)

    /** Call this after parsing a model and format. A missing search mode follows the server default. */
    fun selection(parsed: CommandContext<CommandSourceStack>): NpcBinding =
        NpcBinding(modelId = modelId(parsed), formatId = getString(parsed, FORMAT))
}
