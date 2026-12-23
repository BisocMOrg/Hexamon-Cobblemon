package app.hexamon.cobblemon.common.command.cqrs

import com.google.common.reflect.TypeToken
import java.lang.reflect.Modifier

internal class RequestDispatcher(
    requests: Collection<Class<*>>,
    handlers: Collection<Handler<*, *>>
) {
    private data class Entry(
        val handler: Handler<*, *>,
        val access: RequestAccess
    )

    private val byRequest =
        buildMap<Class<*>, Entry> {
            for (handler in handlers) {
                val type = requestType(handler.javaClass)
                val access = RequestAccess.from(type)
                val previous = put(type, Entry(handler, access))
                check(previous == null) {
                    "Duplicate handlers for ${type.name}: " +
                        "${previous?.handler?.javaClass?.name} and ${handler.javaClass.name}"
                }
            }
            check(
                keys.all { it in requests }
            ) { "Handler found for an undiscovered request: ${keys - requests.toSet()}" }
            for (type in requests) {
                check(containsKey(type)) { "Missing handler for ${type.name}" }
            }
        }

    fun accessFor(type: Class<out Request<*>>): RequestAccess = resolve(type).access

    /** The editor and nested requests skip Brigadier, so this is where every request gets its access check. */
    fun <R> send(
        request: Request<R>,
        context: RequestContext
    ): R {
        val (handler, access) = resolve(request.javaClass)
        if (!access.allows(context.source.isPlayer, context::allowed)) {
            context.reject("You don't have permission to use this action.")
        }

        // The handler's signature gives us T and R. Looking it up in the map loses that type information.
        @Suppress("UNCHECKED_CAST")
        return (handler as Handler<Request<R>, R>).handle(request, context)
    }

    private fun resolve(type: Class<*>): Entry = checkNotNull(byRequest[type]) { "Missing handler for ${type.name}" }

    private fun requestType(handler: Class<*>): Class<*> {
        val contract =
            when {
                CommandHandler::class.java.isAssignableFrom(handler) -> Command::class.java
                QueryHandler::class.java.isAssignableFrom(handler) -> Query::class.java
                else -> error("${handler.name} must implement CommandHandler or QueryHandler")
            }
        // A base class can leave T open and let the concrete handler supply it.
        val parameter = Handler::class.java.typeParameters.first()
        val request = TypeToken.of(handler).resolveType(parameter).type as? Class<*>
        check(request != null && !Modifier.isAbstract(request.modifiers) && contract.isAssignableFrom(request)) {
            "Missing concrete ${contract.simpleName} type for ${handler.name}"
        }
        return request
    }
}
