package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.protocol.ShowdownProtocolNormalizer

/**
 * Cobblemon gives us the whole log each turn. [advance] returns just the new lines this NPC could see.
 * The controller updates the log and the turn number under the same lock.
 */
internal class BattleHistory(
    battle: BattleDescriptor
) {
    private val normalizer = ShowdownProtocolNormalizer(battle)
    private val events = mutableListOf<String>()
    private var consumed = 0

    fun advance(chunks: List<String>): List<String> {
        val delta = chunks.subList(consumed.coerceAtMost(chunks.size), chunks.size)
        val lines = normalizer.normalizeChunks(delta)
        consumed = chunks.size
        lines.filterNotTo(events, ::isPrompt)
        return lines
    }

    /** A new session needs the past events. Replaying old requests would ask it to choose moves we've already made. */
    fun replay(latest: List<String>): List<String> =
        buildList {
            addAll(events)
            latest.lastOrNull(::isPrompt)?.let { add(it) }
        }

    private fun isPrompt(line: String): Boolean = line.startsWith("|request|")
}
