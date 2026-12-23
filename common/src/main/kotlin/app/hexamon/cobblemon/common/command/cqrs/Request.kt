package app.hexamon.cobblemon.common.command.cqrs

/**
 * [R] is what [RequestContext.send] returns. Two requests can return the same type, so the dispatcher looks
 * up the handler by the class of the request itself.
 */
internal sealed interface Request<R>

internal interface Command<R> : Request<R>

internal interface Query<R> : Request<R>
