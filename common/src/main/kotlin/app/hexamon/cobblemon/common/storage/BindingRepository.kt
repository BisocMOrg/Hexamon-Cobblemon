package app.hexamon.cobblemon.common.storage

import app.hexamon.cobblemon.core.domain.NpcBinding
import net.minecraft.resources.ResourceLocation
import java.util.UUID

/** [BindingSavedData] stores one set of NPC overrides and class defaults for the entire world. */
interface BindingRepository {
    fun getNpcBinding(npcUuid: UUID): NpcBinding?

    fun putNpcBinding(
        npcUuid: UUID,
        binding: NpcBinding
    )

    fun removeNpcBinding(npcUuid: UUID): Boolean

    fun allNpcBindings(): Map<UUID, NpcBinding>

    fun getClassBinding(npcClassId: ResourceLocation): NpcBinding?

    fun putClassBinding(
        npcClassId: ResourceLocation,
        binding: NpcBinding
    )

    fun removeClassBinding(npcClassId: ResourceLocation): Boolean

    fun allClassBindings(): Map<ResourceLocation, NpcBinding>
}
