package app.hexamon.cobblemon.core.capture

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Each battle seat gets a JSONL file. When we create a file, prune the oldest ones using the current limit. */
class TranscriptCaptureWriter(
    private val captureDir: Path,
    private val maxFiles: () -> Int
) : TranscriptSink {
    constructor(captureDir: Path, maxFiles: Int) : this(captureDir, { maxFiles })

    private val gson = Gson()
    private val unsafeCharacter = Regex("[^a-zA-Z0-9._-]")

    override fun write(turn: CapturedTurn) {
        Files.createDirectories(captureDir)
        val battle = turn.battleId.replace(unsafeCharacter, "_")
        val seat = turn.seat.replace(unsafeCharacter, "_")
        val file = captureDir.resolve("$battle-$seat.jsonl")
        val isNewFile = Files.notExists(file)
        val entry =
            JsonObject().apply {
                addProperty("ts", turn.recordedAt.toString())
                addProperty("sequence", turn.sequence)
                addProperty("latency_ms", turn.latencyMs)
                turn.returnedChoice?.let { addProperty("choice", it) }
                add("lines", gson.toJsonTree(turn.lines))
            }
        Files.writeString(
            file,
            "${gson.toJson(entry)}\n",
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND
        )
        if (isNewFile) pruneOldFiles()
    }

    private fun pruneOldFiles() {
        val files =
            Files.list(captureDir).use { stream ->
                stream
                    .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".jsonl") }
                    .sorted(Comparator.comparingLong { Files.getLastModifiedTime(it).toMillis() })
                    .toList()
            }
        val excess = files.size - maxFiles()
        if (excess > 0) {
            for (i in 0 until excess) {
                Files.deleteIfExists(files[i])
            }
        }
    }
}
