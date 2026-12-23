package app.hexamon.cobblemon.common.command.chat

import app.hexamon.cobblemon.common.command.presentation.BindingLabel
import app.hexamon.cobblemon.core.domain.NpcBinding
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent

internal object ChatText {
    const val SEPARATOR = "   /   "

    const val ACCENT = 0xF2645E
    const val INK = 0xF2F2EF
    const val MUTED = 0xB5B8C0
    const val CRITICAL = 0xF5904C

    fun text(
        value: String,
        color: Int = INK
    ): MutableComponent = Component.literal(value).withColor(color)

    fun MutableComponent.withTooltip(detail: String): MutableComponent =
        withStyle { it.withHoverEvent(HoverEvent(HoverEvent.Action.SHOW_TEXT, text(detail))) }

    fun heading(
        title: String,
        color: Int = INK
    ): MutableComponent =
        Component
            .empty()
            .append(text("HEXAMON", INK).withStyle { it.withBold(true) })
            .append(text("  /  ", ACCENT))
            .append(text(title, color))

    fun inlineDetail(detail: String): String = detail.replace("\n", SEPARATOR)

    /**
     * A trainer can use the same model as the server default without inheriting it. Check the saved
     * [binding] to decide whether to show "(default)".
     */
    fun description(
        settings: BindingLabel,
        binding: NpcBinding
    ): String =
        buildList {
            add(setting("Model", settings.modelId, binding.modelId == null))
            add(setting("Format", settings.formatId, binding.formatId == null))
            settings.search?.let { add(setting("Search", it, binding.searchMode == null)) }
        }.joinToString("\n")

    private fun setting(
        name: String,
        value: String,
        inherited: Boolean
    ): String = "$name  $value" + if (inherited) " (default)" else ""
}
