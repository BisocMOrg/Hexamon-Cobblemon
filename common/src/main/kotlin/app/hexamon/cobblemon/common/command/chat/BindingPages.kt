package app.hexamon.cobblemon.common.command.chat

import app.hexamon.cobblemon.common.binding.BindingSource
import app.hexamon.cobblemon.common.binding.ResolvedNpcBinding
import app.hexamon.cobblemon.common.command.brigadier.routes.TrainerArgument.Companion.classTarget
import app.hexamon.cobblemon.common.command.brigadier.routes.TrainerArgument.Companion.entityTarget
import app.hexamon.cobblemon.common.command.chat.ChatText.MUTED
import app.hexamon.cobblemon.common.command.chat.ChatText.SEPARATOR
import app.hexamon.cobblemon.common.command.chat.ChatText.description
import app.hexamon.cobblemon.common.command.chat.ChatText.heading
import app.hexamon.cobblemon.common.command.chat.ChatText.text
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommand
import app.hexamon.cobblemon.common.command.cqrs.commands.UnbindCommand
import app.hexamon.cobblemon.common.command.cqrs.queries.BindingsQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.BindingsResult
import app.hexamon.cobblemon.common.command.cqrs.queries.ClassInfoQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.NpcInfoQuery
import app.hexamon.cobblemon.common.command.presentation.BindingLabels
import app.hexamon.cobblemon.core.domain.NpcBinding
import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation

/**
 * Shows the model this NPC uses and where it came from. If the trainer inherits its settings, the player can
 * override them here or follow the Class link to edit the default.
 */
internal fun ChatOutput.showTrainer(
    npc: NPCEntity,
    resolved: ResolvedNpcBinding?
) {
    val classId = npc.npc.id
    val origin =
        when (resolved?.source) {
            BindingSource.EXPLICIT_NPC -> "Individual binding"
            BindingSource.NPC_CLASS -> "Inherited from $classId"
            null -> "Cobblemon AI"
        }
    line(heading(label(npc.name.string)))
    line(text(label(origin, 42), MUTED), detail = "${npc.name.string}\nTrainer ${npc.uuid}\nClass $classId")
    resolved?.binding?.let { showSettings(it) }
    editLinks(
        target = entityTarget(npc.uuid),
        hasDirectBinding = resolved?.source == BindingSource.EXPLICIT_NPC,
        classLink = link("Class", destination(ClassInfoQuery::class.java), arguments = classId.toString())
    )
}

/**
 * Shows the default assigned to [id]. You can have a dozen trainers of this class bound individually and
 * still get "No class binding" here.
 */
internal fun ChatOutput.showTrainerClass(
    id: ResourceLocation,
    binding: NpcBinding?
) {
    line(heading("Trainer class"))
    line(text(label(id.toString(), 42)), detail = if (interactive) id.toString() else "")
    if (binding == null) line(text("No class binding", MUTED)) else showSettings(binding)
    editLinks(target = classTarget(id.toString()), hasDirectBinding = binding != null)
}

private fun ChatOutput.showSettings(binding: NpcBinding) {
    val settings = BindingLabels().forBinding(binding)
    line(text(label(settings.name, 38)), detail = description(settings, binding))
    val search = settings.search?.let { "${SEPARATOR}Search $it" }.orEmpty()
    line(text("Format  ", MUTED).append(text(label(settings.format, 25) + search)))
}

/** The space after the target lets the player press Tab straight away to pick a model. */
private fun ChatOutput.editLinks(
    target: String,
    hasDirectBinding: Boolean,
    classLink: Component? = null
) {
    if (!interactive) return
    val bindLabel = if (hasDirectBinding) "Rebind" else "Bind"
    links(
        link(bindLabel, destination(BindCommand::class.java), arguments = "$target "),
        if (hasDirectBinding) link("Unbind", destination(UnbindCommand::class.java), arguments = target) else null,
        classLink,
        menu()
    )
}

/**
 * Lists the bindings saved in this world. If the player can list trainers but can't inspect them, their
 * names appear as plain text.
 */
internal fun ChatOutput.showBindings(
    bindings: BindingsResult,
    page: Int
) {
    val entries =
        buildList {
            bindings.npcs.forEach { (uuid, binding) ->
                val name = binding.lastKnownNpcLabel.ifBlank { uuid.toString().take(8) }
                add(BindingRow(name, entityTarget(uuid), binding))
            }
            bindings.classes.forEach { (id, binding) ->
                add(BindingRow("Class $id", classTarget(id.toString()), binding, id))
            }
        }
    val labels by lazy { BindingLabels() }
    showPage("Bindings", destination(BindingsQuery::class.java), page, entries) { row ->
        val settings = labels.forBinding(row.binding)
        val detail = description(settings, row.binding)
        val name = label(row.name)
        val inspectLink =
            if (!interactive) {
                null
            } else if (row.classId != null) {
                // The path is already `info class`. Using the full target would give us `info class class ...`.
                link(
                    name,
                    destination(ClassInfoQuery::class.java),
                    arguments = row.classId.toString(),
                    detail = detail
                )
            } else {
                link(
                    name,
                    destination(NpcInfoQuery::class.java),
                    arguments = row.target,
                    detail = detail
                )
            }
        entryRow(inspectLink ?: text(name), settings.name, detail = "${row.target}\n$detail")
    }
}

private data class BindingRow(
    val name: String,
    val target: String,
    val binding: NpcBinding,
    val classId: ResourceLocation? = null
)
