package app.hexamon.cobblemon.common.command.cqrs

import app.hexamon.cobblemon.core.config.ConfigValidationException
import com.mojang.brigadier.exceptions.CommandSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException

class RequestErrorsTest {
    @Test
    fun `successful requests and expected rejections retain their original results`() {
        val success = RequestErrors.guard("read", { error(it) }) { 42 }
        assertEquals(42, success)
        assertEquals("Binding changed.", feedback(RequestRejected("Binding changed.")))
    }

    @Test
    fun `failure during presentation never replays a committed write`() {
        var writes = 0
        var failures = 0
        val result =
            RequestErrors.guard(
                "save",
                onFailure = {
                    failures++
                    assertFalse(it.contains("private body"))
                    assertTrue(it.contains("server log"))
                    0
                }
            ) {
                writes++
                error("private body")
            }
        assertEquals(0, result)
        assertEquals(1, writes)
        assertEquals(1, failures)
    }

    @Test
    fun `reload and IO feedback never includes configuration or upstream details`() {
        val secret = "private fixture value"
        val config = feedback(ConfigValidationException(secret))
        assertEquals("Reload failed. Check the server config.", config)
        val io = feedback(CompletionException(IOException(secret)))
        assertFalse(io.contains(secret))
        assertTrue(io.contains("I/O failure"))
    }

    @Test
    fun `Brigadier syntax errors cancellation shutdown and fatal errors cross the boundary unchanged`() {
        val syntax = CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().create()
        val signals = listOf(syntax, CancellationException(), RejectedExecutionException(), AssertionError())
        for (signal in signals) {
            assertSame(signal, assertThrows(signal.javaClass) { feedback(signal) })
            assertSame(signal, assertThrows(signal.javaClass) { feedback(ExecutionException(signal)) })
        }
    }

    @Test
    fun `interruption is restored and propagated`() {
        try {
            val signal = InterruptedException()
            assertSame(signal, assertThrows(InterruptedException::class.java) { feedback(signal) })
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `sync and async suggestion failures share the fallback without hiding cancellation`() {
        fun empty() = CompletableFuture.completedFuture(emptyList<String>())
        val late = CompletableFuture<List<String>>()
        val async = RequestErrors.guardFuture("suggest", ::empty) { late }
        late.completeExceptionally(IOException("private fixture detail"))
        val sync = RequestErrors.guardFuture("suggest", ::empty) { error("private fixture detail") }
        assertTrue(async.join().isEmpty())
        assertTrue(sync.join().isEmpty())
        val cancelled =
            RequestErrors.guardFuture("suggest", ::empty) {
                CompletableFuture.failedFuture(CancellationException())
            }
        assertThrows(CompletionException::class.java) { cancelled.join() }
    }

    private fun feedback(failure: Throwable): String = RequestErrors.guard("test", { it }) { throw failure }
}
