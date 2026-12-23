package app.hexamon.cobblemon.fabric

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.editor.TrainerUi
import app.hexamon.cobblemon.common.network.TrainerPayload
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import com.mojang.brigadier.CommandDispatcher
import me.lucko.fabric.api.permissions.v0.Permissions
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import java.nio.file.Path

/** Servers without the Fabric Permissions API use Minecraft's operator levels. */
private object FabricPermissionsBridge {
    fun check(
        source: CommandSourceStack,
        permission: HexamonPermission
    ): Boolean = Permissions.check(source, permission.node, permission.defaultOpLevel)
}

object HexamonCobblemonFabric : ModInitializer {
    private val hasFabricPermissionsApi: Boolean by lazy {
        FabricLoader.getInstance().isModLoaded("fabric-permissions-api-v0")
    }

    override fun onInitialize() {
        PayloadTypeRegistry.playS2C().register(TrainerPayload.TYPE, TrainerPayload.CODEC)
        PayloadTypeRegistry.playC2S().register(TrainerPayload.TYPE, TrainerPayload.CODEC)
        ServerPlayNetworking.registerGlobalReceiver(TrainerPayload.TYPE) { payload, context ->
            TrainerUi.receive(context.player(), payload.json)
        }
        HexamonCobblemon.initialize(FabricPlatformAdapter)
    }

    private object FabricPlatformAdapter : HexamonPlatform {
        override val loaderName: String = "fabric"

        override fun modVersion(): String =
            FabricLoader
                .getInstance()
                .getModContainer(HexamonCobblemon.MOD_ID)
                .map { it.metadata.version.friendlyString }
                .orElse("dev")

        override fun configDirectory(): Path = FabricLoader.getInstance().configDir

        override fun gameDirectory(): Path = FabricLoader.getInstance().gameDir

        override fun canSendUi(player: ServerPlayer): Boolean =
            ServerPlayNetworking.canSend(player, TrainerPayload.TYPE)

        override fun sendUi(
            player: ServerPlayer,
            json: String
        ) {
            if (canSendUi(player)) ServerPlayNetworking.send(player, TrainerPayload(json))
        }

        override fun hasPermission(
            source: CommandSourceStack,
            permission: HexamonPermission
        ): Boolean =
            if (hasFabricPermissionsApi) {
                FabricPermissionsBridge.check(source, permission)
            } else {
                source.hasPermission(permission.defaultOpLevel)
            }

        override fun registerCommands(registrar: (CommandDispatcher<CommandSourceStack>) -> Unit) {
            CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
                registrar(dispatcher)
            }
        }

        override fun registerServerLifecycle(
            onStarted: (MinecraftServer) -> Unit,
            onStopping: (MinecraftServer) -> Unit
        ) {
            ServerLifecycleEvents.SERVER_STARTED.register { server -> onStarted(server) }
            ServerLifecycleEvents.SERVER_STOPPING.register { server -> onStopping(server) }
        }
    }
}
