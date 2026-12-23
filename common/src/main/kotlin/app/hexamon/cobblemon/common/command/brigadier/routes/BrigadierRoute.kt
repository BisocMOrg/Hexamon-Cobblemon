package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.brigadier.CommandInput
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Request
import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.CommandSourceStack

/** Converts Brigadier arguments into a request of type [T] and displays the result [R]. */
internal abstract class BrigadierRoute<T : Request<R>, R> {
    /** For `series start`, [node] is the `start` node. Add any arguments that follow it here. */
    abstract fun configure(
        node: LiteralArgumentBuilder<CommandSourceStack>,
        adapter: BrigadierAdapter
    )

    /** Brigadier calls [read] when the command runs. If the handler rejects the request, [present] is skipped. */
    protected fun action(
        adapter: BrigadierAdapter,
        read: (CommandInput) -> T,
        present: CommandInput.(T, R) -> Unit
    ): Command<CommandSourceStack> =
        adapter.execute(javaClass.simpleName) { input ->
            val request = read(input)
            val result = input.context.send(request)
            input.present(request, result)
        }
}

/** Use this for a complete path such as `/hexamon reload` that takes no further arguments. */
internal abstract class SimpleRoute<T : Request<R>, R>(
    private val read: (CommandInput) -> T,
    private val present: CommandInput.(T, R) -> Unit
) : BrigadierRoute<T, R>() {
    @EntryPoint
    final override fun configure(
        node: LiteralArgumentBuilder<CommandSourceStack>,
        adapter: BrigadierAdapter
    ) {
        node.executes(action(adapter, read, present))
    }
}
