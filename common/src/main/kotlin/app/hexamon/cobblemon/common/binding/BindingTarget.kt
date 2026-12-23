package app.hexamon.cobblemon.common.binding

import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * The UUID and saved name are enough to edit an unloaded NPC. Its class ID is only available while it's
 * loaded.
 */
internal sealed interface BindingTarget {
    val label: String

    data class Npc(
        val uuid: UUID,
        override val label: String,
        val classId: ResourceLocation?
    ) : BindingTarget

    data class Class(
        val id: ResourceLocation
    ) : BindingTarget {
        override val label get() = id.toString()
    }
}
