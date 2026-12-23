package app.hexamon.cobblemon.common.command.cqrs

import app.hexamon.cobblemon.common.command.HexamonCommand
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.level.ServerPlayer

/** The player sees [message] verbatim, either in chat or in the editor. */
internal class RequestRejected(
    override val message: String
) : RuntimeException(message)

/**
 * A handler can call [send] again. For example, teleporting to a trainer also looks up its saved binding.
 * Both requests run with the original sender's permissions.
 */
internal class RequestContext
    @JvmOverloads
    constructor(
        val source: CommandSourceStack,
        val platform: HexamonPlatform,
        private val dispatcher: RequestDispatcher = HexamonCommand.dispatcher
    ) {
        fun allowed(node: HexamonPermission): Boolean = platform.hasPermission(source, node)

        /** Use this to decide whether to enable a control. [send] checks again when the player clicks it. */
        fun canSend(type: Class<out Request<*>>): Boolean =
            dispatcher.accessFor(type).allows(source.isPlayer, ::allowed)

        fun reject(message: String): Nothing = throw RequestRejected(message)

        fun player(): ServerPlayer = source.player ?: reject("This action requires a player.")

        fun <R> send(request: Request<R>): R = dispatcher.send(request, this)
    }
