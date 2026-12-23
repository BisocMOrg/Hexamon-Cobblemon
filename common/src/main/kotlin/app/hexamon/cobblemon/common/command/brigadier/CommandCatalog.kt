package app.hexamon.cobblemon.common.command.brigadier

import app.hexamon.cobblemon.common.command.HexamonCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.BrigadierRoute
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.Request
import app.hexamon.cobblemon.common.command.cqrs.RequestAccess
import app.hexamon.cobblemon.common.command.cqrs.RequestDispatcher
import app.hexamon.cobblemon.common.permission.HexamonPermission
import com.google.common.reflect.TypeToken

/** One entry per path. For example, `capture on` and `capture off` both create a SetCaptureCommand. */
internal class CommandRegistration(
    val request: Class<out Request<*>>,
    val definition: SlashCommand,
    val route: BrigadierRoute<*, *>,
    val access: RequestAccess
) {
    val path = definition.path
    val words = path.split(' ')

    fun commandText(arguments: String = ""): String {
        val prefix = "/${HexamonCommand.ROOT} $path"
        return if (arguments.isEmpty()) prefix else "$prefix $arguments"
    }
}

/**
 * The menu uses the group and position from each command's annotation. If two commands share a position,
 * they appear in alphabetical order by path.
 */
internal class CommandCatalog(
    requests: List<Class<out Request<*>>>,
    dispatcher: RequestDispatcher,
    routes: List<BrigadierRoute<*, *>>
) {
    val entries: List<CommandRegistration>
    private val byRequest: Map<Class<out Request<*>>, List<CommandRegistration>>
    private val menu: List<CommandRegistration>

    init {
        val parsers = routes.associateBy { it.javaClass.asSubclass(BrigadierRoute::class.java) }
        val paths = mutableMapOf<String, CommandRegistration>()
        for (request in requests) {
            val access = dispatcher.accessFor(request)
            for (definition in request.getAnnotationsByType(SlashCommand::class.java)) {
                val route =
                    checkNotNull(parsers[definition.route.java]) {
                        "Missing route ${definition.route.java.name} for ${request.name}"
                    }
                val entry = CommandRegistration(request, definition, route, access)
                validate(entry)
                val previous = paths.put(entry.path, entry)
                check(previous == null) {
                    "Duplicate command '${entry.path}' on ${previous?.request?.name} and ${request.name}"
                }
            }
        }
        check(paths.isNotEmpty()) { "No Hexamon commands discovered" }
        entries = paths.values.sortedBy { it.path }
        val unused = routes - entries.map { it.route }.toSet()
        check(unused.isEmpty()) { "Unregistered routes: ${unused.joinToString { it.javaClass.name }}" }
        byRequest = entries.groupBy { it.request }
        menu =
            entries
                .filter { it.definition.label.isNotEmpty() }
                .sortedWith(compareBy({ it.definition.group }, { it.definition.order }, { it.path }))
    }

    /**
     * Use this when a request has a single path. If it has aliases, use the specific registration for the
     * link.
     */
    fun destination(request: Class<out Request<*>>): CommandRegistration =
        checkNotNull(byRequest[request]?.singleOrNull()) { "Expected one chat destination for ${request.name}" }

    fun visibleMenu(
        isPlayer: Boolean,
        allowed: (HexamonPermission) -> Boolean
    ): List<CommandRegistration> = menu.filter { it.access.allows(isPlayer, allowed) }

    private fun validate(entry: CommandRegistration) {
        val definition = entry.definition
        check(PATH.matches(entry.path)) { "Invalid command path '${entry.path}' on ${entry.request.name}" }
        check(definition.label.isEmpty() || definition.label.isNotBlank()) { "Blank label on ${entry.path}" }
        check(!definition.runOnClick || Query::class.java.isAssignableFrom(entry.request)) {
            "A write cannot run on click: ${entry.path}"
        }
        val parameter = BrigadierRoute::class.java.typeParameters.first()
        val actual = TypeToken.of(entry.route.javaClass).resolveType(parameter).type
        check(actual == entry.request) {
            "Expected ${entry.request.name} for ${entry.route.javaClass.name}, found ${actual.typeName}"
        }
    }

    private companion object {
        val PATH = Regex("[a-z][a-z0-9_-]*( [a-z][a-z0-9_-]*)*")
    }
}
