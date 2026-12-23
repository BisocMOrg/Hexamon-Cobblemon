package app.hexamon.cobblemon.common.command.cqrs

import app.hexamon.cobblemon.core.config.ConfigValidationException
import com.mojang.brigadier.exceptions.CommandSyntaxException
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.channels.ClosedByInterruptException
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException

/**
 * If a save succeeds and sending the reply fails, the binding is already in the world. [guard] reports the
 * error without running the action a second time.
 *
 * Use a fixed name for the operation. It goes into the log alongside the error reference.
 */
internal object RequestErrors {
    private val logger = LoggerFactory.getLogger(RequestErrors::class.java)

    fun <T> guard(
        operation: String,
        onFailure: (String) -> T,
        action: () -> T
    ): T =
        try {
            action()
        } catch (failure: Exception) {
            onFailure(message(operation, failure))
        }

    /** A tab completion provider can throw before it returns a future, or the future itself can fail. */
    fun <T> guardFuture(
        operation: String,
        fallback: () -> CompletableFuture<T>,
        action: () -> CompletableFuture<T>
    ): CompletableFuture<T> =
        guard(operation, { fallback() }) {
            action().exceptionallyCompose { error ->
                message(operation, error)
                fallback()
            }
        }

    private fun message(
        operation: String,
        failure: Throwable
    ): String =
        when (failure) {
            is RequestRejected -> failure.message
            is CommandSyntaxException, is CancellationException, is RejectedExecutionException, is Error ->
                throw failure
            is InterruptedException, is ClosedByInterruptException -> {
                Thread.currentThread().interrupt()
                throw failure
            }
            is CompletionException, is ExecutionException ->
                failure.cause?.let { message(operation, it) } ?: report(operation, failure)
            else -> report(operation, failure)
        }

    /** A parse error can include the config line it failed to read, including the server's API key. */
    private fun report(
        operation: String,
        failure: Throwable
    ): String {
        val reference = UUID.randomUUID().toString().take(8)
        val frames =
            failure.stackTrace
                .filter { it.className.startsWith("app.hexamon.cobblemon.") }
                .take(4)
                .joinToString(" <- ") { "${it.className}.${it.methodName}:${it.lineNumber}" }
        logger.error("Hexamon {} failed [{}] {} at {}", operation, reference, failure.javaClass.name, frames)
        return when (failure) {
            is ConfigValidationException -> "Reload failed. Check the server config."
            is IOException -> "I/O failure. Check the server log for $reference."
            else -> "Unexpected Hexamon error. Check the server log for $reference."
        }
    }
}
