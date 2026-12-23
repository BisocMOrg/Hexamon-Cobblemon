package app.hexamon.cobblemon.common.command

import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.BrigadierRoute
import app.hexamon.cobblemon.common.command.brigadier.suggestions.CommandSuggestions
import app.hexamon.cobblemon.common.command.cqrs.CommandGateway
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Handler
import app.hexamon.cobblemon.common.command.cqrs.Request
import app.hexamon.cobblemon.common.command.cqrs.RequestAccess

/**
 * A route can inherit its public methods. For example, all the paged commands get their `configure` method
 * from `PagedRoute`, so we check inherited methods as well.
 */
internal object EndpointValidation {
    fun validate(type: Class<*>) {
        val request = Request::class.java.isAssignableFrom(type)
        val executable =
            Handler::class.java.isAssignableFrom(type) ||
                BrigadierRoute::class.java.isAssignableFrom(type) ||
                CommandSuggestions::class.java.isAssignableFrom(type) ||
                CommandGateway::class.java.isAssignableFrom(type)
        check(request || type.getAnnotationsByType(SlashCommand::class.java).isEmpty()) {
            "@SlashCommand belongs on a request: ${type.name}"
        }
        if (request) {
            check(!executable) { "Separate request data from executable components: ${type.name}" }
            RequestAccess.from(type)
            return
        }
        if (!executable) return
        check(type.isAnnotationPresent(EntryPoint::class.java)) { "Missing @EntryPoint on ${type.name}" }
        for (method in type.methods) {
            if (method.declaringClass == Any::class.java || method.isSynthetic || method.isBridge) continue
            check(method.isAnnotationPresent(EntryPoint::class.java)) {
                "Missing @EntryPoint on ${type.name}.${method.name} (declared by ${method.declaringClass.name})"
            }
        }
    }
}
