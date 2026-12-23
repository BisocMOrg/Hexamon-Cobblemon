package app.hexamon.cobblemon.common.command

import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.SimpleRoute
import app.hexamon.cobblemon.common.command.brigadier.suggestions.ModelSuggestions
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandHandler
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommand
import app.hexamon.cobblemon.common.command.cqrs.queries.CatalogQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.HelpQuery
import app.hexamon.cobblemon.common.discovery.ClassDiscovery
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission.ADMIN
import app.hexamon.cobblemon.common.permission.HexamonPermission.INFO
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.exceptions.CommandSyntaxException
import io.mockk.every
import io.mockk.mockk
import net.minecraft.commands.CommandSourceStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class CommandModuleTest {
    @RequiresPermission(INFO)
    @SlashCommand("probe count", CountRoute::class, label = "Read count", runOnClick = true)
    object Count : Query<Int>

    abstract class ConstantHandler<T : Query<Int>> : QueryHandler<T, Int> {
        @EntryPoint
        override fun handle(
            request: T,
            context: RequestContext
        ) = 7
    }

    @EntryPoint
    class CountHandler : ConstantHandler<Count>()

    @EntryPoint
    object CountRoute : SimpleRoute<Count, Int>({ Count }, { _, count -> assertEquals(7, count) })

    @RequiresPermission(ADMIN)
    @SlashCommand("probe reset", ResetRoute::class, label = "Reset")
    object Reset : Command<Unit>

    @EntryPoint
    object ResetHandler : CommandHandler<Reset, Unit> {
        @EntryPoint
        override fun handle(
            request: Reset,
            context: RequestContext
        ) = Unit
    }

    @EntryPoint
    object ResetRoute : SimpleRoute<Reset, Unit>({ Reset }, { _, _ -> })

    @RequiresPermission(INFO)
    @SlashCommand("probe count", DuplicateRoute::class)
    object Duplicate : Query<Int>

    @EntryPoint
    class DuplicateHandler : ConstantHandler<Duplicate>()

    @EntryPoint
    object DuplicateRoute : SimpleRoute<Duplicate, Int>({ Duplicate }, { _, _ -> })

    @RequiresPermission(INFO)
    @SlashCommand("wrong", CountRoute::class)
    object Mismatch : Query<Int>

    @EntryPoint
    class MismatchHandler : ConstantHandler<Mismatch>()

    @RequiresPermission(ADMIN)
    @SlashCommand("danger", UnsafeRoute::class, label = "Unsafe", runOnClick = true)
    object Unsafe : Command<Unit>

    @EntryPoint
    object UnsafeHandler : CommandHandler<Unsafe, Unit> {
        @EntryPoint
        override fun handle(
            request: Unsafe,
            context: RequestContext
        ) = Unit
    }

    @EntryPoint
    object UnsafeRoute : SimpleRoute<Unsafe, Unit>({ Unsafe }, { _, _ -> })

    private val countTypes = listOf(Count::class.java, CountHandler::class.java, CountRoute::class.java)
    private val types = countTypes + listOf(Reset::class.java, ResetHandler::class.java, ResetRoute::class.java)

    @Test
    fun `discovery loads production request permissions and menu metadata`() {
        val module = CommandModule.discover(ClassDiscovery.classes(HexamonCommand::class.java))
        assertEquals(HexamonPermission.BIND, module.dispatcher.accessFor(BindCommand::class.java).permission)
        assertEquals(HexamonPermission.MODELS, module.dispatcher.accessFor(CatalogQuery::class.java).permission)
        assertEquals("help", module.catalog.destination(HelpQuery::class.java).path)
    }

    @Test
    fun `a new query appears in both menu and tree without a change to chat code`() {
        val module = CommandModule.discover(types.reversed())
        val source = mockk<CommandSourceStack>(relaxed = true)
        val platform = mockk<HexamonPlatform>()
        var grant = INFO
        every { platform.hasPermission(source, any()) } answers { secondArg<HexamonPermission>() == grant }
        val context = RequestContext(source, platform, module.dispatcher)

        fun commands() =
            CommandDispatcher<CommandSourceStack>().also {
                BrigadierAdapter(platform, module).register(it)
            }
        val first = commands()
        val second = commands()
        assertNotSame(first.root.getChild("hexamon"), second.root.getChild("hexamon"))
        val query = module.catalog.visibleMenu(false, context::allowed).single()
        assertEquals("Read count", query.definition.label)
        assertEquals(1, first.execute(query.commandText().removePrefix("/"), source))
        assertThrows(CommandSyntaxException::class.java) { second.execute("hexamon probe reset", source) }
        grant = ADMIN
        assertEquals(
            "Reset",
            module.catalog
                .visibleMenu(false, context::allowed)
                .single()
                .definition.label
        )
        assertEquals(1, second.execute("hexamon probe reset", source))
        assertThrows(CommandSyntaxException::class.java) { first.execute("hexamon probe count", source) }
    }

    @Test
    fun `ambiguous routes mismatched parsers and unsafe click actions fail at startup`() {
        val duplicates = listOf(Duplicate::class.java, DuplicateHandler::class.java, DuplicateRoute::class.java)
        reject("Duplicate command", types + duplicates)
        reject("Mismatch", types + listOf(Mismatch::class.java, MismatchHandler::class.java))
        reject("write cannot run", listOf(Unsafe::class.java, UnsafeHandler::class.java, UnsafeRoute::class.java))
        reject("Missing route", countTypes - CountRoute::class.java)
        reject("Missing handler", countTypes - CountHandler::class.java)
        val adapter = BrigadierAdapter(mockk(), CommandModule.discover(types))
        val missing =
            assertThrows(IllegalStateException::class.java) { adapter.suggestions(ModelSuggestions::class.java) }
        assertTrue(missing.message.orEmpty().contains(ModelSuggestions::class.java.name))
    }

    private fun reject(
        message: String,
        classes: List<Class<*>>
    ) {
        val error = assertThrows(IllegalStateException::class.java) { CommandModule.discover(classes) }
        assertTrue(error.message.orEmpty().contains(message), error.message)
    }
}
