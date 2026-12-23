package app.hexamon.cobblemon.common.command

import app.hexamon.cobblemon.common.command.brigadier.CommandCatalog
import app.hexamon.cobblemon.common.command.brigadier.routes.BrigadierRoute
import app.hexamon.cobblemon.common.command.brigadier.suggestions.CommandSuggestions
import app.hexamon.cobblemon.common.command.cqrs.Handler
import app.hexamon.cobblemon.common.command.cqrs.Request
import app.hexamon.cobblemon.common.command.cqrs.RequestDispatcher
import app.hexamon.cobblemon.common.discovery.ClassDiscovery
import java.lang.reflect.Modifier

/**
 * Minecraft can rebuild the command tree several times while the mod is loaded. Each tree uses the same
 * handlers and tab completions.
 */
internal class CommandModule private constructor(
    val dispatcher: RequestDispatcher,
    val catalog: CommandCatalog,
    private val suggestions: Map<Class<out CommandSuggestions>, CommandSuggestions>
) {
    fun suggestions(type: Class<out CommandSuggestions>): CommandSuggestions =
        checkNotNull(suggestions[type]) { "Missing suggestion provider ${type.name}" }

    companion object {
        /** Builds the dispatcher first so the chat menu and command tree can use the permissions it found. */
        fun discover(classes: List<Class<*>>): CommandModule {
            val concrete = classes.filterNot { it.isSynthetic || Modifier.isAbstract(it.modifiers) }
            concrete.forEach(EndpointValidation::validate)

            val requests =
                concrete
                    .filter { Request::class.java.isAssignableFrom(it) }
                    .map { it.asSubclass(Request::class.java) }
            val handlers = ClassDiscovery.components<Handler<*, *>>(concrete)
            val dispatcher = RequestDispatcher(requests, handlers)

            val routes = ClassDiscovery.components<BrigadierRoute<*, *>>(concrete)
            val catalog = CommandCatalog(requests, dispatcher, routes)
            val providers =
                ClassDiscovery
                    .components<CommandSuggestions>(concrete)
                    .associateBy { it.javaClass.asSubclass(CommandSuggestions::class.java) }
            return CommandModule(dispatcher, catalog, providers)
        }
    }
}
