package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.chat.ChatOutput
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument

/** With no page number we show page 1. Changing pages runs the same query again. */
internal abstract class PagedRoute<T : Query<R>, R>(
    private val query: T,
    private val show: ChatOutput.(R, Int) -> Unit
) : BrigadierRoute<T, R>() {
    @EntryPoint
    final override fun configure(
        node: LiteralArgumentBuilder<CommandSourceStack>,
        adapter: BrigadierAdapter
    ) {
        node.executes(action(adapter, { query }) { _, result -> chat.show(result, 1) })
        val page =
            action(adapter, { query }) { _, result ->
                chat.show(result, IntegerArgumentType.getInteger(parsed, "page"))
            }
        node.then(argument("page", IntegerArgumentType.integer(1)).executes(page))
    }
}
