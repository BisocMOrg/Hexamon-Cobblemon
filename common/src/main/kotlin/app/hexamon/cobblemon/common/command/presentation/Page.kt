package app.hexamon.cobblemon.common.command.presentation

/**
 * Page numbers start at 1. If you remove the only row on the last page, the previous page becomes the last
 * one.
 */
internal class Page<T> private constructor(
    val items: List<T>,
    val number: Int,
    val pages: Int
) {
    companion object {
        fun <T> of(
            rows: List<T>,
            requested: Int,
            size: Int
        ): Page<T> {
            require(size > 0) { "Page size must be positive" }
            val pages = ((rows.size - 1).coerceAtLeast(0) / size) + 1
            val number = requested.coerceIn(1, pages)
            val start = (number - 1) * size
            val end = start + minOf(size, rows.size - start)
            return Page(rows.subList(start, end), number, pages)
        }
    }
}
