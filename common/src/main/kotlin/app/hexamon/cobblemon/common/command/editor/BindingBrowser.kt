package app.hexamon.cobblemon.common.command.editor

import app.hexamon.cobblemon.common.binding.NpcTargetResolver
import app.hexamon.cobblemon.common.command.cqrs.queries.BindingsQuery
import app.hexamon.cobblemon.common.command.presentation.BindingLabels
import app.hexamon.cobblemon.common.command.presentation.DisplayText
import app.hexamon.cobblemon.common.command.presentation.Page
import app.hexamon.cobblemon.common.network.BindingPage
import com.cobblemon.mod.common.entity.npc.NPCEntity

/**
 * Builds one page of saved trainers and classes. The server looks up loaded trainers by UUID to get their
 * current names and locations.
 */
internal object BindingBrowser {
    fun page(
        access: EditorAccess,
        query: String,
        page: Int
    ): BindingPage {
        val bindings = access.context.send(BindingsQuery)
        val labels = BindingLabels()

        val trainers =
            bindings.npcs.asSequence().map { (uuid, binding) ->
                val live = NpcTargetResolver.findLoaded(access.player, uuid)
                val model = labels.forBinding(binding)
                BindingEntry(
                    label = live.editorLabel(binding.lastKnownNpcLabel, "Trainer"),
                    modelId = model.modelId,
                    modelName = model.name,
                    portrait = model.portrait,
                    uuid = uuid,
                    savedName = binding.lastKnownNpcLabel,
                    classId = live?.let { it.npc.id.toString() }.orEmpty(),
                    location = if (live != null && access.canTeleport) location(live) else null
                )
            }

        val classes =
            bindings.classes.asSequence().map { (id, binding) ->
                val model = labels.forBinding(binding)
                BindingEntry(
                    label = id.path,
                    classId = id.toString(),
                    modelId = model.modelId,
                    modelName = model.name,
                    portrait = model.portrait
                )
            }

        return bindingPage(trainers + classes, query, page, access.canManage, access.canTeleport)
    }

    private fun location(npc: NPCEntity): String {
        val dimension = npc.level().dimension().location()
        val label =
            when (dimension.toString()) {
                "minecraft:overworld" -> "Overworld"
                "minecraft:the_nether" -> "Nether"
                "minecraft:the_end" -> "The End"
                else -> DisplayText.label(dimension.path.replace('_', ' ').replaceFirstChar { it.titlecase() }, 20)
            }
        val pos = npc.blockPosition()
        return "$label · ${pos.x} ${pos.y} ${pos.z}"
    }
}

private const val BINDINGS_PER_PAGE = 4
private val whitespace = Regex("\\s+")
private val bindingOrder =
    compareBy<BindingEntry> { it.uuid == null }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
        .thenBy { it.uuid }
        .thenBy { it.classId }

/** Search before shortening labels for display. The UUID breaks ties between trainers with the same name. */
internal fun bindingPage(
    entries: Sequence<BindingEntry>,
    query: String,
    page: Int,
    canManage: Boolean,
    canTeleport: Boolean
): BindingPage {
    val terms = query.trim().split(whitespace).filter { it.isNotBlank() }
    val matches = entries.filter { it.matches(terms) }.toMutableList()
    matches.sortWith(bindingOrder)
    val current = Page.of(matches, page, BINDINGS_PER_PAGE)
    val rows = current.items.map { it.row(canManage, canTeleport) }
    return BindingPage(rows, current.number, current.pages, query, matches.size)
}
