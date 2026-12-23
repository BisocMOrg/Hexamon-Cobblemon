package app.hexamon.cobblemon.common.command.editor

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.chat.CommandFeedback
import app.hexamon.cobblemon.common.command.cqrs.CommandGateway
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequestErrors
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommand
import app.hexamon.cobblemon.common.command.cqrs.commands.TeleportCommand
import app.hexamon.cobblemon.common.command.cqrs.commands.UnbindCommand
import app.hexamon.cobblemon.common.command.cqrs.queries.CatalogQuery
import app.hexamon.cobblemon.common.network.BindingPage
import app.hexamon.cobblemon.common.network.TrainerAction
import app.hexamon.cobblemon.common.network.TrainerCodec
import app.hexamon.cobblemon.common.network.TrainerPayload
import app.hexamon.cobblemon.common.network.TrainerRequest
import app.hexamon.cobblemon.common.network.TrainerSelection
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.SearchMode
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.level.ServerPlayer
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

/** With `/execute as`, the player receiving the editor can have different permissions from the command source. */
internal fun RequestContext.matchesEditorAccess(recipient: CommandSourceStack): Boolean =
    HexamonPermission.entries.all { allowed(it) == platform.hasPermission(recipient, it) }

/**
 * [open] sends the player their first view. When they save, [receive] uses the token from that view to find
 * the trainer and check what the player originally saw.
 */
@EntryPoint
object TrainerUi : CommandGateway {
    private const val TOO_LARGE = "Catalog too large for the editor. Use /hexamon help."
    private val sessions = WeakHashMap<ServerPlayer, EditorSession>()

    /**
     * If the player clicks the third row, we need the third result they saw, even if someone has since added
     * or removed a binding.
     */
    private class EditorSession(
        val token: String,
        val platform: HexamonPlatform,
        val bindings: BindingPage?,
        target: EditorTarget?
    ) {
        private val uuid = target?.uuid
        private val remote = target?.remote == true
        private val originalBindings = target?.bindings
        private val catalog = HexamonCobblemon.catalogCache()
        private val openedAt = System.nanoTime()

        private fun expired(): Boolean = System.nanoTime() - openedAt > TimeUnit.MINUTES.toNanos(5)

        fun resolve(access: EditorAccess): EditorTarget? = access.resolve(uuid, remote, originalBindings?.classId)

        /** The button had to be available when we sent the row, and the player still needs permission now. */
        fun requireRow(
            access: EditorAccess,
            request: TrainerRequest
        ): UUID {
            val context = access.context
            if (!access.canList || expired()) context.reject("List expired. Select the trainer again.")
            val row = request.row?.let { bindings?.rows?.getOrNull(it) }
            val id = row?.uuid?.let(UUID::fromString) ?: context.reject("Binding no longer exists.")
            if (request.action == TrainerAction.TELEPORT) {
                if (!access.canTeleport || !row.teleport) context.reject("Teleport unavailable.")
            } else if (!access.canManage || !row.manage) {
                context.reject("You cannot manage this trainer.")
            }
            return id
        }

        /**
         * A catalog refresh updates the existing cache. A config reload replaces it, so the defaults the
         * player saw may have changed.
         */
        fun requireEditable(
            access: EditorAccess,
            target: EditorTarget?,
            action: TrainerAction
        ): EditorTarget {
            val context = access.context
            if (expired()) context.reject("Editor expired. Review settings.")
            if (target == null || !access.canInspect) context.reject("Trainer unavailable. Select it again.")
            if (catalog !== HexamonCobblemon.catalogCache()) {
                context.reject("Settings changed. Check your choices again.")
            }
            if (originalBindings?.matches(target.bindings, action) != true) {
                context.reject("Binding changed. Review the new settings.")
            }
            return target
        }
    }

    private data class Reply(
        val target: EditorTarget?,
        val message: String = "",
        val error: Boolean = false
    )

    /** Returns false when `/hexamon` should fall back to chat. */
    @EntryPoint
    internal fun open(context: RequestContext): Boolean {
        val player = context.source.player ?: return false
        if (!context.platform.canSendUi(player)) return false
        if (!context.matchesEditorAccess(player.createCommandSourceStack())) return false
        val access = EditorAccess(context)
        val target = access.lookedAt()
        if (target == null && !access.canBrowse) return false
        val opened = sendView(access, Reply(target), page = 1, query = "")
        if (!opened) CommandFeedback.fail(context.source, TOO_LARGE)
        return opened
    }

    /**
     * If the player clicks Save twice, both packets carry the same token. We remove the session before
     * applying the first edit, so the second packet has nothing to act on.
     */
    @EntryPoint
    fun receive(
        player: ServerPlayer,
        json: String
    ) {
        val session = sessions[player] ?: return
        val request = TrainerCodec.request(json) ?: return
        if (session.token != request.token) return
        sessions.remove(player)

        RequestErrors.guard("editor.reply", { reason -> closeEditor(player, session, reason) }) {
            if (session.platform.canSendUi(player)) respond(player, session, request)
        }
    }

    /** After a rejected edit, show the player what is saved now so they can review it and try again. */
    private fun respond(
        player: ServerPlayer,
        session: EditorSession,
        request: TrainerRequest
    ) {
        val access = EditorAccess(RequestContext(player.createCommandSourceStack(), session.platform))
        val target = session.resolve(access)
        val rowAction = request.action == TrainerAction.MANAGE || request.action == TrainerAction.TELEPORT
        val reply =
            RequestErrors.guard(
                operation = "editor.${request.action.name}",
                onFailure = { reason -> Reply(session.resolve(access), reason, error = true) }
            ) {
                if (rowAction) {
                    selectRow(access, session, request)
                } else {
                    applyToTarget(access, session, request, target)
                }
            }

        val previous = session.bindings
        val page = if (rowAction) previous?.page ?: 1 else request.page
        val query = if (rowAction) previous?.query else request.query ?: previous?.query
        if (!sendView(access, reply, page, query.orEmpty(), session.token)) access.context.reject(TOO_LARGE)
    }

    /** If we can't build the next view, send just the error so the client can leave the waiting screen. */
    private fun closeEditor(
        player: ServerPlayer,
        session: EditorSession,
        reason: String
    ) {
        sessions.remove(player)
        val platform = session.platform
        RequestErrors.guard("editor.close", { Unit }) {
            if (platform.canSendUi(player)) platform.sendUi(player, TrainerCodec.closeNotice(reason, session.token))
        }
    }

    private fun selectRow(
        access: EditorAccess,
        session: EditorSession,
        request: TrainerRequest
    ): Reply {
        val uuid = session.requireRow(access, request)
        val context = access.context
        if (request.action == TrainerAction.TELEPORT) {
            val label = context.send(TeleportCommand(uuid))
            CommandFeedback.confirm(context.source, "Teleported to $label")
            return Reply(null)
        }
        val selected = access.remote(uuid) ?: context.reject("Binding no longer exists.")
        return Reply(selected)
    }

    /** An expired screen can still be refreshed. Saving or removing a binding requires a current view. */
    private fun applyToTarget(
        access: EditorAccess,
        session: EditorSession,
        request: TrainerRequest,
        current: EditorTarget?
    ): Reply {
        if (request.action == TrainerAction.REFRESH) return Reply(current)
        val target = session.requireEditable(access, current, request.action)
        val context = access.context
        val message =
            when (request.action) {
                TrainerAction.REMOVE -> {
                    context.send(UnbindCommand(target.bindingTarget()))
                    "NPC override removed"
                }
                TrainerAction.SAVE -> {
                    saveBinding(context, target, request.selection)
                    "Binding saved"
                }
                else -> context.reject("Unknown action.")
            }
        CommandFeedback.confirm(context.source, "$message · ${target.label}")
        // If we just removed an override, the trainer might now have a different model.
        return Reply(session.resolve(access), message)
    }

    /** The editor has no policy selector. Keep the policy the trainer already had. */
    private fun saveBinding(
        context: RequestContext,
        target: EditorTarget,
        draft: TrainerSelection?
    ) {
        if (draft == null) context.reject("Invalid selection.")
        val search = draft.search?.let { SearchMode.fromWireOrKey(it) ?: context.reject("Invalid search mode.") }
        if (context.send(CatalogQuery).models.isEmpty()) context.reject("Catalog unavailable. Try again later.")
        val binding =
            NpcBinding(
                modelId = draft.model,
                formatId = draft.format,
                searchMode = search,
                policyMode = target.resolved?.binding?.policyMode
            )
        context.send(BindCommand(target.bindingTarget(), binding))
    }

    /** Returns false when the view won't fit in a packet. [replyTo] is null the first time the editor opens. */
    private fun sendView(
        access: EditorAccess,
        reply: Reply,
        page: Int,
        query: String,
        replyTo: String? = null
    ): Boolean {
        val player = access.player
        val context = access.context
        val token = UUID.randomUUID().toString()
        val target = reply.target
        val view = access.snapshot(token, target, page, query, reply.message, reply.error)
        val json = TrainerCodec.encode(view.copy(replyTo = replyTo))
        if (json.length > TrainerPayload.MAX_CHARS) {
            sessions.remove(player)
            return false
        }
        val session = EditorSession(token, context.platform, view.bindings, target)
        context.platform.sendUi(player, json)
        sessions[player] = session
        return true
    }
}
