package app.hexamon.cobblemon.common.client

/**
 * [TrainerStage] and [TrainerScreen] use the same coordinates so a click on the model name
 * opens its picker at any GUI scale. The portraits split at 45% of the frame. When search is
 * available, the settings below split down the middle.
 */
internal class TrainerLayout(
    val frame: Box,
    searchModes: List<String>
) {
    val portraits: Box = Box(frame.x, frame.y + 31, frame.w, 91)
    val dividerX: Int = frame.x + frame.w * 45 / 100
    private val portraitSize: Int = (frame.w / 5).coerceAtMost(83)

    val trainerPortrait: Box = Box(frame.x + 1, portraits.y + 1, portraitSize, portraits.h - 1)
    val trainerTextX: Int = trainerPortrait.end + 2
    val trainerTextWidth: Int = dividerX - trainerTextX - 13

    // Leave room between the link badge and the model portrait for the clickable name.
    private val modelX: Int = dividerX + 18
    val modelField: Box = Box(modelX, portraits.y + 30, frame.end - modelX - portraitSize, 25)
    val modelPortrait: Box =
        Box(
            frame.end - portraitSize - 2,
            portraits.center - portraitSize / 2,
            portraitSize,
            portraitSize
        )

    val headingY: Int = portraits.y + 24
    val nameY: Int = portraits.y + 43
    val captionY: Int = portraits.y + 63

    val settings: Box = Box(frame.x, portraits.bottom + 2, frame.w, 49)
    val settingsHeadingY: Int = settings.y + 10
    val settingsHeadingWidth: Int = settings.w / 2 - 20
    val modes: List<String> = searchModes.distinct()

    /** With only one search mode, the format picker takes the entire row. */
    val searchDividerX: Int? = if (modes.size > 1) settings.x + settings.w / 2 else null
    val formatField: Box =
        Box(
            settings.x + 11,
            settings.y + 17,
            (searchDividerX ?: settings.end) - settings.x - 22,
            23
        )

    fun searchButton(index: Int): Box {
        val split = checkNotNull(searchDividerX) { "This model has no selectable search modes" }
        val cellWidth = (settings.end - split - 20) / modes.size
        return Box(split + 10 + index * cellWidth, formatField.y, cellWidth - 2, formatField.h)
    }
}
