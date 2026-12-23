package app.hexamon.cobblemon.core.session

import java.nio.charset.StandardCharsets

/**
 * Hexamon limits both the number of lines and their UTF-8 byte count. A replay can span several
 * calls, but each Showdown event must fit on one line. See `hexamon-web-domain/src/completions.rs`.
 */
object PayloadChunker {
    const val MAX_LINES_PER_CALL: Int = 256
    const val MAX_LINE_BYTES: Int = 16 * 1024
    const val MAX_CALL_PAYLOAD_BYTES: Int = 256 * 1024

    fun chunk(lines: List<String>): List<List<String>> {
        if (lines.isEmpty()) return emptyList()
        val batches = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var currentBytes = 0

        for (raw in lines) {
            val sanitized = raw.replace("\r", "").replace("\n", "")
            val lineBytes = sanitized.toByteArray(StandardCharsets.UTF_8).size
            require(lineBytes <= MAX_LINE_BYTES) {
                "Single Showdown protocol line exceeds $MAX_LINE_BYTES bytes ($lineBytes bytes)"
            }
            val wouldExceedLines = current.size >= MAX_LINES_PER_CALL
            val wouldExceedBytes = current.isNotEmpty() && currentBytes + lineBytes > MAX_CALL_PAYLOAD_BYTES
            if (wouldExceedLines || wouldExceedBytes) {
                batches += current
                current = mutableListOf()
                currentBytes = 0
            }
            current += sanitized
            currentBytes += lineBytes
        }

        if (current.isNotEmpty()) {
            batches += current
        }
        return batches
    }
}
