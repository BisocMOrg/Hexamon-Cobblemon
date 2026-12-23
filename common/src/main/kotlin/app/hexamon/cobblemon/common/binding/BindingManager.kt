package app.hexamon.cobblemon.common.binding

import app.hexamon.cobblemon.common.storage.BindingRepository
import app.hexamon.cobblemon.core.domain.NpcBinding
import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.resources.ResourceLocation
import java.util.UUID

internal enum class UnbindResult { CLASS_REMOVED, NPC_UNLOADED, CLASS_RESTORED, COBBLEMON_AI }

/**
 * Writes individual and class bindings to the current world. A single-player client can switch worlds
 * without restarting Minecraft, so we look up the repository on each call.
 */
internal class BindingManager(
    private val repositoryProvider: () -> BindingRepository?
) : BindingService {
    /**
     * Returns the saved binding with the operator's name and the time of the edit, or null if the world
     * isn't available.
     */
    fun bind(
        target: BindingTarget,
        settings: NpcBinding,
        actor: String
    ): NpcBinding? {
        val repository = repositoryProvider() ?: return null
        val saved =
            settings.copy(
                boundAtEpochMillis = System.currentTimeMillis(),
                boundByName = actor,
                lastKnownNpcLabel = target.label
            )
        when (target) {
            is BindingTarget.Npc -> repository.putNpcBinding(target.uuid, saved)
            is BindingTarget.Class -> repository.putClassBinding(target.id, saved)
        }
        return saved
    }

    /** Returns null if there was nothing to remove or the world isn't available. */
    fun unbind(target: BindingTarget): UnbindResult? {
        val repository = repositoryProvider() ?: return null
        return when (target) {
            is BindingTarget.Class -> if (repository.removeClassBinding(target.id)) UnbindResult.CLASS_REMOVED else null
            is BindingTarget.Npc -> {
                val classId = target.classId
                when {
                    !repository.removeNpcBinding(target.uuid) -> null
                    classId == null -> UnbindResult.NPC_UNLOADED
                    repository.getClassBinding(classId) != null -> UnbindResult.CLASS_RESTORED
                    else -> UnbindResult.COBBLEMON_AI
                }
            }
        }
    }

    override fun resolveForNpc(npc: NPCEntity): ResolvedNpcBinding? {
        val repository = repositoryProvider() ?: return null
        val explicit = repository.getNpcBinding(npc.uuid)
        if (explicit != null) return ResolvedNpcBinding(explicit, BindingSource.EXPLICIT_NPC, null)
        val classId = npc.npc.id
        val inherited = repository.getClassBinding(classId) ?: return null
        return ResolvedNpcBinding(inherited, BindingSource.NPC_CLASS, classId)
    }

    override fun allNpcBindings(): Map<UUID, NpcBinding> = repositoryProvider()?.allNpcBindings().orEmpty()

    override fun allClassBindings(): Map<ResourceLocation, NpcBinding> =
        repositoryProvider()?.allClassBindings().orEmpty()

    override fun getExplicitNpcBinding(npcUuid: UUID): NpcBinding? = repositoryProvider()?.getNpcBinding(npcUuid)

    override fun getClassBinding(classId: ResourceLocation): NpcBinding? =
        repositoryProvider()?.getClassBinding(classId)
}
