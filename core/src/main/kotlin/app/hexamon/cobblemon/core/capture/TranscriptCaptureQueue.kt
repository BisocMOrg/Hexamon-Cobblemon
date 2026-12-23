package app.hexamon.cobblemon.core.capture

import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * A single worker writes turns in the order they arrive. If the disk falls behind and the queue
 * fills up, we drop the incoming frame so the battle can continue.
 */
class TranscriptCaptureQueue(
    private val sink: TranscriptSink,
    capacity: Int = DEFAULT_CAPACITY
) : AutoCloseable {
    private val pending = AtomicInteger()
    private val dropped = AtomicLong()
    private val failed = AtomicLong()
    private val worker =
        ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(capacity),
            Thread
                .ofPlatform()
                .daemon()
                .name("hexamon-capture")
                .factory(),
            { _, _ -> discard(1) }
        )

    val pendingCount: Int get() = pending.get()
    val droppedCount: Long get() = dropped.get()
    val failedCount: Long get() = failed.get()

    fun submit(turn: CapturedTurn) {
        pending.incrementAndGet()
        try {
            worker.execute { write(turn) }
        } catch (_: RuntimeException) {
            // The caller still has to deliver the move if the worker couldn't start.
            pending.decrementAndGet()
            failed.incrementAndGet()
        }
    }

    private fun write(turn: CapturedTurn) {
        try {
            sink.write(turn)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            dropped.incrementAndGet()
        } catch (failure: Exception) {
            failed.incrementAndGet()
            LOGGER.warn("Transcript write failed ({})", failure.javaClass.simpleName)
        } finally {
            pending.decrementAndGet()
        }
    }

    /** Stop accepting new turns. If [timeout] expires, count any frames still waiting in the queue as dropped. */
    fun shutdown(timeout: Duration) {
        worker.shutdown()
        try {
            if (!worker.awaitTermination(timeout.toNanos(), TimeUnit.NANOSECONDS)) discard(worker.shutdownNow().size)
        } catch (_: InterruptedException) {
            discard(worker.shutdownNow().size)
            Thread.currentThread().interrupt()
        }
        if (droppedCount > 0) LOGGER.warn("Dropped {} transcript frames", droppedCount)
    }

    private fun discard(count: Int) {
        dropped.addAndGet(count.toLong())
        pending.addAndGet(-count)
    }

    override fun close() = shutdown(Duration.ofSeconds(2))

    companion object {
        private const val DEFAULT_CAPACITY = 64
        private val LOGGER = LoggerFactory.getLogger(TranscriptCaptureQueue::class.java)
    }
}
