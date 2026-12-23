package app.hexamon.cobblemon.common.binding

import app.hexamon.cobblemon.core.domain.NpcBinding
import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.resources.ResourceLocation
import java.util.UUID

enum class BindingSource {
    EXPLICIT_NPC,
    NPC_CLASS
}

/** The binding in effect. [classId] is present only when the NPC inherits its class default. */
data class ResolvedNpcBinding(
    val binding: NpcBinding,
    val source: BindingSource,
    val classId: ResourceLocation?
)

/** Read access to the current world's trainer bindings. */
interface BindingService {
    /** An individual override takes precedence over the class default. If neither exists, this returns null. */
    fun resolveForNpc(npc: NPCEntity): ResolvedNpcBinding?

    /** Includes trainers in unloaded chunks. */
    fun allNpcBindings(): Map<UUID, NpcBinding>

    /** A saved class ID can outlive the datapack that registered it. */
    fun allClassBindings(): Map<ResourceLocation, NpcBinding>

    /** The despawn check uses this lookup because a class default shouldn't keep every NPC of that class alive. */
    fun getExplicitNpcBinding(npcUuid: UUID): NpcBinding?

    /** This is the binding an NPC would inherit if we removed its override. */
    fun getClassBinding(classId: ResourceLocation): NpcBinding?
}
