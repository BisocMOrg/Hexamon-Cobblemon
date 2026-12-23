package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.binding.BindingTarget
import app.hexamon.cobblemon.common.binding.NpcTargetResolver
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import com.cobblemon.mod.common.entity.npc.NPCEntity
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.commands.arguments.ResourceLocationArgument
import net.minecraft.resources.ResourceLocation
import java.util.UUID

internal enum class TrainerArgument {
    CROSSHAIR,
    SELECTOR,
    CLASS;

    /**
     * A class ID is enough for a class binding. For an individual trainer, we save its UUID and last known
     * name.
     */
    fun bindingTarget(
        context: RequestContext,
        parsed: CommandContext<CommandSourceStack>
    ): BindingTarget =
        if (this == CLASS) {
            BindingTarget.Class(classId(parsed))
        } else {
            val entity = npc(context, parsed)
            BindingTarget.Npc(entity.uuid, entity.name.string, entity.npc.id)
        }

    fun npc(
        context: RequestContext,
        parsed: CommandContext<CommandSourceStack>
    ): NPCEntity {
        if (this == SELECTOR) {
            val entity = EntityArgument.getEntity(parsed, TARGET)
            return entity as? NPCEntity
                ?: context.reject("Choose a Cobblemon trainer. ${entity.name.string} isn't an NPC.")
        }
        check(this == CROSSHAIR)
        val player = context.source.player ?: context.reject("Specify entity <selector> or class <npc_class>.")
        val reach = HexamonCobblemon.currentConfig().defaults.raycastReachBlocks
        return NpcTargetResolver.findLookedAtNpc(player, reach)
            ?: context.reject("Look at a trainer within ${reach.toInt()} blocks and try again.")
    }

    companion object {
        const val ENTITY_LITERAL = "entity"
        const val CLASS_LITERAL = "class"
        const val TARGET = "target"
        const val NPC_CLASS = "npc_class"

        /** The player can look away before clicking. The UUID keeps the link pointing at the original trainer. */
        fun entityTarget(uuid: UUID): String = "$ENTITY_LITERAL $uuid"

        /** Keep the space after `class` so Tab offers class IDs as soon as the template opens. */
        fun classTarget(id: String = ""): String = "$CLASS_LITERAL $id"

        fun classId(parsed: CommandContext<CommandSourceStack>): ResourceLocation =
            ResourceLocationArgument.getId(parsed, NPC_CLASS)
    }
}
