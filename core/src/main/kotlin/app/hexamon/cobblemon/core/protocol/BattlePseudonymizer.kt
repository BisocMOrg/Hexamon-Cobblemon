package app.hexamon.cobblemon.core.protocol

import java.util.Locale

/** Reuse one instance throughout a battle so events and private requests use the same aliases. */
class BattlePseudonymizer {
    private val playerRawToAlias: MutableMap<String, String> = HashMap()
    private val sideToPlayerAlias: MutableMap<String, String> = HashMap()
    private val pokemonAliasesBySide: MutableMap<String, MutableMap<String, String>> = HashMap()

    fun registerPlayer(
        side: String,
        rawName: String
    ): String {
        val normSide = normalizeSide(side)
        val alias = sideToPlayerAlias.getOrPut(normSide) { defaultPlayerAlias(normSide) }
        val trimmed = rawName.trim()
        if (trimmed.isNotEmpty()) {
            playerRawToAlias[trimmed] = alias
        }
        return alias
    }

    fun playerAliasForSide(side: String): String {
        val normSide = normalizeSide(side)
        return sideToPlayerAlias.getOrPut(normSide) { defaultPlayerAlias(normSide) }
    }

    fun playerAliasByName(rawName: String): String? = playerRawToAlias[rawName.trim()]

    fun pokemonAlias(
        side: String,
        rawIdentifier: String
    ): String {
        val normSide = normalizeSide(side)
        val trimmed = rawIdentifier.trim()
        val perSide = pokemonAliasesBySide.getOrPut(normSide) { LinkedHashMap() }
        return perSide.getOrPut(trimmed) {
            val nextIndex = perSide.size + 1
            "${normSide}m$nextIndex"
        }
    }

    private fun normalizeSide(side: String): String {
        val lower = side.trim().lowercase(Locale.ROOT)
        return if (lower.length >= 2) lower.substring(0, 2) else lower
    }

    private fun defaultPlayerAlias(normSide: String): String =
        when (normSide) {
            "p1" -> "Player1"
            "p2" -> "Trainer2"
            else -> "Seat_${normSide.uppercase(Locale.ROOT)}"
        }
}
