package app.hexamon.cobblemon.common.network

import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.SearchMode
import com.google.gson.Gson
import com.google.gson.JsonParseException

/**
 * The server sends the sections this player can use. A missing [bindings] section hides the
 * tab, while a page with zero matches keeps the search field available.
 *
 * [app.hexamon.cobblemon.common.command.editor.TrainerUi] keeps the original binding and the
 * rows behind [token]. Once the server accepts a matching request, the next editable view
 * gets a fresh token, even if the change was refused.
 */
data class TrainerView(
    val token: String,
    val target: TrainerTarget?,
    val models: List<TrainerModel>,
    val formats: Map<String, String>,
    val defaults: TrainerSelection,
    val bindings: BindingPage?,
    val status: List<TrainerRow>?,
    val notice: String = "",
    val error: Boolean = false,
    val replyTo: String? = null
) {
    /** Opening /hexamon starts a new view. Replies carry [replyTo] so a late answer can't reopen a closed screen. */
    fun acceptsPending(pendingToken: String?): Boolean = replyTo == null || replyTo == pendingToken

    /** An error without a new token ends the exchange. There is no page to retry from. */
    val terminal: Boolean get() = error && token.isEmpty()

    fun model(selection: TrainerSelection): TrainerModel? {
        val id = selection.model ?: defaults.model
        return models.find { it.id.equals(id, ignoreCase = true) }
    }

    fun formatName(id: String?): String =
        when {
            id == null -> "Server default"
            id.equals(NpcBinding.AUTO_FORMAT, ignoreCase = true) -> "Auto"
            else -> formats[id] ?: formats.entries.find { it.key.equals(id, ignoreCase = true) }?.value ?: id
        }

    private fun supportsFormat(
        choice: TrainerModel?,
        id: String?
    ): Boolean =
        NpcBinding.AUTO_FORMAT.equals(id, ignoreCase = true) ||
            choice?.formats.orEmpty().any { it.equals(id, ignoreCase = true) }

    /** Check whether the draft still works with this catalog. The server checks again on Save. */
    fun canSave(selection: TrainerSelection): Boolean {
        val choice = model(selection) ?: return false
        val format = selection.format ?: defaults.format
        val mode = selection.search ?: defaults.search
        return target?.canBind == true && choice.ready && supportsFormat(choice, format) && mode in choice.modes
    }

    /**
     * Keep the format if the new model supports it. We turn search off explicitly because a
     * server default could otherwise switch the player to a more expensive mode.
     */
    fun changeModel(
        selection: TrainerSelection,
        id: String?
    ): TrainerSelection {
        val next = selection.copy(model = id)
        val effectiveFormat = next.format ?: defaults.format
        val compatibleFormat = if (supportsFormat(model(next), effectiveFormat)) next.format else NpcBinding.AUTO_FORMAT
        return next.copy(format = compatibleFormat, search = SearchMode.OFF.key)
    }
}

/**
 * [explicit] tells the editor whether Save will create or update an NPC override.
 * [hasClassBinding] determines whether removing it offers Restore class or Unbind.
 */
data class TrainerTarget(
    val id: Int,
    val uuid: String,
    val name: String,
    val source: String,
    val selection: TrainerSelection,
    val explicit: Boolean,
    val canBind: Boolean,
    val canUnbind: Boolean,
    val hasClassBinding: Boolean
)

/** Offline models stay visible so the player can recognize a previously saved choice. */
data class TrainerModel(
    val id: String,
    val name: String,
    val descriptor: String,
    val portrait: String,
    val available: Boolean,
    val formats: List<String>,
    val modes: List<String>
) {
    val ready: Boolean get() = available && formats.isNotEmpty()
}

/**
 * A null field follows [TrainerView.defaults]. Choosing [NpcBinding.AUTO_FORMAT] asks the
 * server to match each battle even when the configured default names a specific format.
 */
data class TrainerSelection(
    val model: String? = null,
    val format: String? = null,
    val search: String? = null
)

/** Status and bindings share this row. Only individual trainers have a UUID and row actions. */
data class TrainerRow(
    val label: String,
    val value: String,
    val detail: String = "",
    val uuid: String? = null,
    val location: String? = null,
    val manage: Boolean = false,
    val teleport: Boolean = false,
    val portrait: String = "",
    val unloaded: Boolean = false
)

/** Pages start at one. [total] counts matches across all pages for the current search. */
data class BindingPage(
    val rows: List<TrainerRow>,
    val page: Int,
    val pages: Int,
    val query: String = "",
    val total: Int = 0
)

enum class TrainerAction { REFRESH, SAVE, REMOVE, MANAGE, TELEPORT }

/**
 * Only [TrainerAction.SAVE] carries the edited [selection]. Manage and Teleport use a zero-based
 * [row] on the page identified by [token]. The server looks up the NPC and its current location.
 */
data class TrainerRequest(
    val token: String,
    val action: TrainerAction,
    val page: Int,
    val selection: TrainerSelection? = null,
    val query: String? = null,
    val row: Int? = null
)

/** Both loaders exchange these data classes as JSON. Renaming a field changes the packet format. */
object TrainerCodec {
    const val QUERY_LIMIT = 64
    private const val REQUEST_LIMIT = 1_024
    private val gson = Gson()

    fun encode(view: TrainerView): String = gson.toJson(view)

    fun encode(request: TrainerRequest): String = gson.toJson(request)

    /** A full view may be too large to send. This notice still fits and needs no catalog lookup. */
    internal fun closeNotice(
        reason: String,
        replyTo: String? = null
    ): String =
        encode(
            TrainerView(
                token = "",
                target = null,
                models = emptyList(),
                formats = emptyMap(),
                defaults = TrainerSelection(),
                bindings = null,
                status = null,
                notice = reason.take(160),
                error = true,
                replyTo = replyTo
            )
        )

    /** Gson can leave required text null. Check it here so a missing label can't crash a tab the player opens later. */
    fun view(json: String): TrainerView {
        val view = requireNotNull(gson.fromJson(json, TrainerView::class.java))
        require(view.token.isNotBlank() || view.terminal)
        requireNotNull(view.notice)
        view.status?.forEach(::validateRow)
        view.bindings?.let { page ->
            requireNotNull(page.query)
            page.rows.forEach(::validateRow)
        }
        return view
    }

    private fun validateRow(row: TrainerRow) {
        requireNotNull(row.label)
        requireNotNull(row.value)
        requireNotNull(row.detail)
        requireNotNull(row.portrait)
    }

    /** Malformed requests are ignored before they can consume the player's token. */
    fun request(json: String): TrainerRequest? {
        if (json.length > REQUEST_LIMIT) return null
        return try {
            val request = gson.fromJson(json, TrainerRequest::class.java) ?: return null
            request.takeIf {
                !it.token.isNullOrBlank() &&
                    it.action in TrainerAction.entries &&
                    it.page >= 1 &&
                    it.query.orEmpty().length <= QUERY_LIMIT
            }
        } catch (_: JsonParseException) {
            null
        }
    }
}
