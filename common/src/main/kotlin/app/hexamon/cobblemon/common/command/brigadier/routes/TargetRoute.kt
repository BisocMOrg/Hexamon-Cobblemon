package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.brigadier.suggestions.NpcClassSuggestions
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Request
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.commands.arguments.ResourceLocationArgument

/**
 * With no target, the player uses the trainer under their crosshair. The console needs `entity` or `class`.
 *
 * `info class` has a separate query and permission check, so [InfoRoute] leaves that path to
 * [ClassInfoRoute].
 */
internal abstract class TargetRoute<T : Request<R>, R>(
    private val includeClass: Boolean = true
) : BrigadierRoute<T, R>() {
    @EntryPoint
    final override fun configure(
        node: LiteralArgumentBuilder<CommandSourceStack>,
        adapter: BrigadierAdapter
    ) {
        val entity = argument(TrainerArgument.TARGET, EntityArgument.entity())
        configureTarget(node, adapter, TrainerArgument.CROSSHAIR)
        configureTarget(entity, adapter, TrainerArgument.SELECTOR)
        node.then(literal(TrainerArgument.ENTITY_LITERAL).then(entity))

        if (includeClass) {
            val trainerClass = classArgument(adapter)
            configureTarget(trainerClass, adapter, TrainerArgument.CLASS)
            node.then(literal(TrainerArgument.CLASS_LITERAL).then(trainerClass))
        }
    }

    protected abstract fun configureTarget(
        parent: ArgumentBuilder<CommandSourceStack, *>,
        adapter: BrigadierAdapter,
        target: TrainerArgument
    )
}

/**
 * A removed datapack can leave a binding behind. Tab lists currently registered IDs, but the player can
 * still type the old ID to unbind it.
 */
internal fun classArgument(adapter: BrigadierAdapter) =
    argument(TrainerArgument.NPC_CLASS, ResourceLocationArgument.id())
        .suggests(adapter.suggestions(NpcClassSuggestions::class.java))
