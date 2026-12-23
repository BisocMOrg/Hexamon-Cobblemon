package app.hexamon.cobblemon.common.command

import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.brigadier.routes.BrigadierRoute
import app.hexamon.cobblemon.common.command.brigadier.suggestions.CommandSuggestions
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandGateway
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import net.minecraft.commands.CommandSourceStack
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class EndpointValidationTest {
    private object UnmarkedWrite : Command<Unit>

    private object UnmarkedRead : Query<Unit>

    private object UnmarkedHandler : QueryHandler<UnmarkedRead, Unit> {
        @EntryPoint
        override fun handle(
            request: UnmarkedRead,
            context: RequestContext
        ) = Unit
    }

    private object UnmarkedRoute : BrigadierRoute<UnmarkedRead, Unit>() {
        @EntryPoint
        override fun configure(
            node: LiteralArgumentBuilder<CommandSourceStack>,
            adapter: BrigadierAdapter
        ) = Unit
    }

    private object UnmarkedSuggestions : CommandSuggestions {
        @EntryPoint
        override fun getSuggestions(
            context: CommandContext<CommandSourceStack>,
            builder: SuggestionsBuilder
        ) = builder.buildFuture()
    }

    @EntryPoint
    private object MissingMethod : QueryHandler<UnmarkedRead, Unit> {
        override fun handle(
            request: UnmarkedRead,
            context: RequestContext
        ) = Unit
    }

    private abstract class BaseRoute : BrigadierRoute<UnmarkedRead, Unit>() {
        @EntryPoint
        override fun configure(
            node: LiteralArgumentBuilder<CommandSourceStack>,
            adapter: BrigadierAdapter
        ) = Unit

        fun exposedHelper() = Unit
    }

    @EntryPoint
    private object Inherited : BaseRoute()

    @EntryPoint
    private object PacketReceiver : CommandGateway {
        fun receive() = Unit
    }

    @Test
    fun `startup rejects every unannotated kind of endpoint`() {
        reject(UnmarkedWrite::class.java, "@RequiresPermission")
        reject(UnmarkedRead::class.java, "@RequiresPermission")
        reject(UnmarkedHandler::class.java, "@EntryPoint")
        reject(UnmarkedRoute::class.java, "@EntryPoint")
        reject(UnmarkedSuggestions::class.java, "@EntryPoint")
    }

    @Test
    fun `class metadata cannot mask unannotated public methods including inherited helpers`() {
        reject(MissingMethod::class.java, "@EntryPoint", "handle")
        reject(Inherited::class.java, "@EntryPoint", "exposedHelper")
        reject(PacketReceiver::class.java, "@EntryPoint", "receive")
    }

    private fun reject(
        type: Class<*>,
        annotation: String,
        method: String = ""
    ) {
        val failure = assertThrows(IllegalStateException::class.java) { CommandModule.discover(listOf(type)) }
        val message = failure.message.orEmpty()
        assertTrue(message.contains(annotation) && message.contains(type.name) && message.contains(method), message)
    }
}
