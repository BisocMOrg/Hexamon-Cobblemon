package app.hexamon.cobblemon.common.command

import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.discovery.ClassDiscovery
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import com.mojang.brigadier.CommandDispatcher
import net.minecraft.commands.CommandSourceStack

/** Both loaders call [install] once. Minecraft calls [register] each time it needs a fresh command tree. */
object HexamonCommand {
    internal const val ROOT = "hexamon"

    internal val module = CommandModule.discover(ClassDiscovery.classes(HexamonCommand::class.java))

    internal val dispatcher get() = module.dispatcher

    fun install(platform: HexamonPlatform) {
        platform.registerCommands { register(it, platform) }
    }

    fun register(
        dispatcher: CommandDispatcher<CommandSourceStack>,
        platform: HexamonPlatform
    ) {
        BrigadierAdapter(platform, module).register(dispatcher)
    }
}
