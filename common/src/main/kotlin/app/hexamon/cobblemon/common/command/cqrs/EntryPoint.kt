package app.hexamon.cobblemon.common.command.cqrs

/**
 * Marks a handler, route, completion provider or packet receiver and its public methods. Put the permission
 * and optional slash command on the request itself.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
internal annotation class EntryPoint

/** A packet receiver that can issue commands, such as the trainer editor. */
internal interface CommandGateway
