package app.hexamon.cobblemon.common.command.editor

import app.hexamon.cobblemon.common.command.presentation.DisplayText
import app.hexamon.cobblemon.common.network.TrainerRow
import java.util.UUID

/** Class rows have no [uuid], so they don't get Manage or Teleport buttons. */
internal data class BindingEntry(
    val label: String,
    val modelId: String,
    val modelName: String = modelId,
    val uuid: UUID? = null,
    val savedName: String = "",
    val classId: String = "",
    val location: String? = null,
    val portrait: String = ""
) {
    /**
     * The search terms can match different fields. For example, the player can type part of a name and part
     * of a model ID.
     */
    fun matches(terms: List<String>): Boolean {
        if (terms.isEmpty()) return true
        val id = uuid?.toString() ?: "class"
        val fields = listOf(label, savedName, classId, modelName, modelId, id, id.replace("-", ""))
        return terms.all { term -> fields.any { it.contains(term, ignoreCase = true) } }
    }

    /** Players without teleport access see "Location hidden" even if the trainer is unloaded. */
    fun row(
        canManage: Boolean,
        canTeleport: Boolean
    ): TrainerRow {
        val id = uuid?.toString()
        val destination = location?.takeIf { id != null && canTeleport }
        val detail = id?.take(8) ?: "Class · ${classId.substringBefore(':')}"
        return TrainerRow(
            label = DisplayText.label(label, 48),
            value = DisplayText.label(modelName.ifBlank { "Server default" }, 48),
            detail = DisplayText.label(detail, 48),
            uuid = id,
            location = destination,
            manage = id != null && canManage,
            teleport = destination != null,
            portrait = portrait,
            unloaded = id != null && canTeleport && destination == null
        )
    }
}
