package app.hexamon.cobblemon.core.capture

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TranscriptCaptureQueueTest {
    private val recordedAt = Instant.parse("2026-02-01T10:15:30Z")

    private fun turn(
        sequence: Int,
        lines: List<String> = listOf("|turn|$sequence"),
        choice: String? = "move 1"
    ): CapturedTurn =
        CapturedTurn(
            battleId = "arena/one",
            seat = "p2",
            sequence = sequence,
            normalizedLines = lines,
            returnedChoice = choice,
            latencyMs = 42L,
            recordedAt = recordedAt
        )

    /** The first write waits on [release]. We can fill the queue while that write is still in progress. */
    private class GatedSink(
        private val ignoreInterrupt: Boolean = false
    ) : TranscriptSink {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val threads = CopyOnWriteArrayList<Thread>()
        val written = CopyOnWriteArrayList<CapturedTurn>()

        override fun write(turn: CapturedTurn) {
            threads.add(Thread.currentThread())
            if (turn.sequence == 1) {
                entered.countDown()
                try {
                    check(release.await(30, TimeUnit.SECONDS))
                } catch (error: InterruptedException) {
                    interrupted.countDown()
                    if (!ignoreInterrupt) throw error
                    check(release.await(30, TimeUnit.SECONDS))
                }
            }
            written.add(turn)
        }
    }

    @Test
    fun `one worker drains accepted snapshots in order even if the caller reuses its lines`() {
        val sink = GatedSink()
        val queue = TranscriptCaptureQueue(sink, capacity = 2)
        val producer = Thread.currentThread()
        val lines = mutableListOf("|turn|2", "|request|{}")
        try {
            queue.submit(turn(1))
            assertTrue(sink.entered.await(5, TimeUnit.SECONDS))
            queue.submit(turn(2, lines))
            lines.clear()
            lines.add("|turn|3")
            queue.submit(turn(3, lines))
            assertTrue(sink.written.isEmpty())
        } finally {
            sink.release.countDown()
            queue.close()
        }
        assertEquals(listOf(1, 2, 3), sink.written.map { it.sequence })
        assertEquals(listOf("|turn|2", "|request|{}"), sink.written[1].lines)
        assertEquals(listOf("|turn|3"), sink.written[2].lines)
        assertEquals(1, sink.threads.distinct().size)
        assertFalse(producer in sink.threads)
        assertEquals(0L, queue.droppedCount)
        assertEquals(0L, queue.failedCount)
    }

    @Test
    fun `a full queue drops only the newest frame and a closed queue refuses more work`() {
        val sink = GatedSink()
        val queue = TranscriptCaptureQueue(sink, capacity = 1)
        try {
            queue.submit(turn(1))
            assertTrue(sink.entered.await(5, TimeUnit.SECONDS))
            queue.submit(turn(2))
            queue.submit(turn(3))
            assertEquals(1L, queue.droppedCount)
            assertEquals(2, queue.pendingCount)
            assertEquals(1, sink.threads.size)
        } finally {
            sink.release.countDown()
            queue.close()
        }
        queue.submit(turn(4))
        assertEquals(listOf(1, 2), sink.written.map { it.sequence })
        assertEquals(2L, queue.droppedCount)
        assertEquals(0, queue.pendingCount)
        assertEquals(0L, queue.failedCount)
    }

    @Test
    fun `a sink failure is counted once and the next frame still reaches storage`() {
        val written = CopyOnWriteArrayList<Int>()
        val sink =
            TranscriptSink {
                if (it.sequence == 2) throw IOException("Storage unavailable")
                written.add(it.sequence)
            }
        val queue = TranscriptCaptureQueue(sink)
        queue.use {
            it.submit(turn(1))
            it.submit(turn(2))
            it.submit(turn(3))
        }
        assertEquals(listOf(1, 3), written)
        assertEquals(1L, queue.failedCount)
        assertEquals(0L, queue.droppedCount)
    }

    @Test
    fun `expired shutdown budget discards pending frames while an uninterruptible write is still blocked`() {
        val sink = GatedSink(ignoreInterrupt = true)
        val queue = TranscriptCaptureQueue(sink, capacity = 2)
        try {
            queue.submit(turn(1))
            assertTrue(sink.entered.await(5, TimeUnit.SECONDS))
            queue.submit(turn(2))
            queue.submit(turn(3))

            // The sink ignores interrupts. Shutdown has to return before we let the write finish.
            val stopped = CompletableFuture.runAsync { queue.shutdown(Duration.ZERO) }
            stopped.get(5, TimeUnit.SECONDS)
            assertTrue(sink.interrupted.await(5, TimeUnit.SECONDS))
            assertTrue(sink.written.isEmpty())
            assertEquals(2L, queue.droppedCount)
        } finally {
            sink.release.countDown()
            queue.close()
        }
        assertEquals(listOf(1), sink.written.map { it.sequence })
        assertEquals(2L, queue.droppedCount)
        assertEquals(0L, queue.failedCount)
    }

    @Test
    fun `interrupted shutdown restores the caller interrupt and accounts for both pending and active writes`() {
        val sink = GatedSink()
        val queue = TranscriptCaptureQueue(sink, capacity = 1)
        try {
            queue.submit(turn(1))
            assertTrue(sink.entered.await(5, TimeUnit.SECONDS))
            queue.submit(turn(2))
            Thread.currentThread().interrupt()
            queue.shutdown(Duration.ofSeconds(5))
            // Thread.interrupted() also clears the flag, otherwise await() below would throw.
            assertTrue(Thread.interrupted())
            assertTrue(sink.interrupted.await(5, TimeUnit.SECONDS))
        } finally {
            Thread.interrupted()
            sink.release.countDown()
            queue.close()
        }
        assertTrue(sink.written.isEmpty())
        assertEquals(2L, queue.droppedCount)
        assertEquals(0L, queue.failedCount)
    }

    @Test
    fun `JSONL preserves seat and frame order and rotates the oldest transcript at the current limit`(
        @TempDir directory: Path
    ) {
        val oldest = Files.writeString(directory.resolve("old-p1.jsonl"), "{}\n")
        val recent = Files.writeString(directory.resolve("recent-p1.jsonl"), "{}\n")
        val unrelated = Files.writeString(directory.resolve("notes.txt"), "fixture")
        // Files created one after another can have the same modification time.
        Files.setLastModifiedTime(oldest, FileTime.from(Instant.parse("2000-01-01T00:00:00Z")))
        Files.setLastModifiedTime(recent, FileTime.from(Instant.parse("2001-01-01T00:00:00Z")))
        val limit = AtomicInteger(3)
        val writer = TranscriptCaptureWriter(directory, limit::get)
        val lines = listOf("|turn|1", "|message|A \"quoted\" Pokémon")
        val queue = TranscriptCaptureQueue(writer)
        limit.set(2)
        queue.use {
            it.submit(turn(1, lines))
            it.submit(turn(2, choice = null))
        }
        assertEquals(0L, queue.failedCount)
        assertFalse(Files.exists(oldest))
        assertTrue(Files.exists(recent))
        assertEquals("fixture", Files.readString(unrelated))

        val records = Files.readAllLines(directory.resolve("arena_one-p2.jsonl")).map { JsonParser.parseString(it) }
        assertEquals(2, records.size)
        val first = records.first().asJsonObject
        assertEquals(setOf("ts", "sequence", "latency_ms", "choice", "lines"), first.keySet())
        assertEquals(recordedAt.toString(), first["ts"].asString)
        assertEquals(1, first["sequence"].asInt)
        assertEquals(42L, first["latency_ms"].asLong)
        assertEquals("move 1", first["choice"].asString)
        assertEquals(lines, first.getAsJsonArray("lines").map { it.asString })
        val second = records.last().asJsonObject
        assertEquals(2, second["sequence"].asInt)
        assertFalse(second.has("choice"))
    }
}
