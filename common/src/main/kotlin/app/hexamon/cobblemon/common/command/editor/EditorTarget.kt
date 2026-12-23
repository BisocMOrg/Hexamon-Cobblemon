package app.hexamon.cobblemon.common.command.editor

import app.hexamon.cobblemon.common.binding.BindingTarget
import app.hexamon.cobblemon.common.binding.ResolvedNpcBinding
import app.hexamon.cobblemon.common.network.TrainerAction
import app.hexamon.cobblemon.core.domain.NpcBinding
import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * Suppose the player clicks Restore class and another operator changes the class default before they
 * confirm. The NPC's own binding hasn't changed, but the player would get a different model. That's why
 * [matches] also checks [fallback] on removal.
 */
internal data class EditorBindings(
    val effective: ResolvedNpcBinding?,
    val classId: ResourceLocation?,
    val fallback: NpcBinding?
) {
    fun matches(
        current: EditorBindings,
        action: TrainerAction
    ): Boolean = if (action == TrainerAction.REMOVE) this == current else effective == current.effective
}

/** [entity] can be null for a saved trainer outside the loaded chunks. A nearby edit always has a live NPC. */
internal data class EditorTarget(
    val uuid: UUID,
    val entity: NPCEntity?,
    val remote: Boolean,
    val bindings: EditorBindings
) {
    /** Null if Cobblemon is choosing the trainer's moves. */
    val resolved: ResolvedNpcBinding? get() = bindings.effective

    val label: String = entity.editorLabel(resolved?.binding?.lastKnownNpcLabel, uuid.toString().take(8))

    fun bindingTarget(): BindingTarget.Npc = BindingTarget.Npc(uuid, label, bindings.classId)
}

/** Use the name on the live NPC if it has been renamed since the binding was saved. */
internal fun NPCEntity?.editorLabel(
    savedName: String?,
    fallback: String
): String = this?.name?.string?.takeIf { it.isNotBlank() } ?: savedName?.takeIf { it.isNotBlank() } ?: fallback
