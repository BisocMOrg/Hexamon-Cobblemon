package app.hexamon.cobblemon.common.command.cqrs

/**
 * The same handler instance serves every player. Use [RequestContext] for the current sender and keep
 * anything specific to this invocation local to [handle].
 */
internal interface Handler<T : Request<R>, R> {
    fun handle(
        request: T,
        context: RequestContext
    ): R
}

internal interface CommandHandler<T : Command<R>, R> : Handler<T, R>

internal interface QueryHandler<T : Query<R>, R> : Handler<T, R>
