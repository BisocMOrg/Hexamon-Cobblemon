package app.hexamon.cobblemon.common.platform

import app.hexamon.cobblemon.common.permission.HexamonPermission
import com.mojang.brigadier.CommandDispatcher
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import java.nio.file.Path

/** The Fabric and NeoForge entry points supply the loader-specific command, permission and networking hooks. */
interface HexamonPlatform {
    val loaderName: String

    fun modVersion(): String

    fun configDirectory(): Path

    fun gameDirectory(): Path

    fun hasPermission(
        source: CommandSourceStack,
        permission: HexamonPermission
    ): Boolean

    fun registerCommands(registrar: (CommandDispatcher<CommandSourceStack>) -> Unit)

    fun canSendUi(player: ServerPlayer): Boolean

    fun sendUi(
        player: ServerPlayer,
        json: String
    )

    fun registerServerLifecycle(
        onStarted: (MinecraftServer) -> Unit,
        onStopping: (MinecraftServer) -> Unit
    )
}
