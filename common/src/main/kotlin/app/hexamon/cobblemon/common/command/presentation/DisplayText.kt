package app.hexamon.cobblemon.common.command.presentation

internal object DisplayText {
    const val LABEL_LIMIT = 22
    private val whitespace = Regex("\\s+")

    /** Shorten a display name without cutting a character in half. Links still use the full identifier. */
    fun label(
        value: String,
        limit: Int = LABEL_LIMIT
    ): String {
        val clean = value.trim().replace(whitespace, " ")
        if (clean.codePointCount(0, clean.length) <= limit) return clean
        return clean.take(clean.offsetByCodePoints(0, limit - 1)) + "…"
    }
}
