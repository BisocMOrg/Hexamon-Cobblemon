package app.hexamon.cobblemon.neoforge

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.editor.TrainerUi
import app.hexamon.cobblemon.common.network.TrainerPayload
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import com.mojang.brigadier.CommandDispatcher
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.neoforged.fml.ModList
import net.neoforged.fml.common.Mod
import net.neoforged.fml.loading.FMLPaths
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.RegisterCommandsEvent
import net.neoforged.neoforge.event.server.ServerStartedEvent
import net.neoforged.neoforge.event.server.ServerStoppingEvent
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import net.neoforged.neoforge.server.permission.PermissionAPI
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent
import net.neoforged.neoforge.server.permission.nodes.PermissionNode
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS
import java.nio.file.Path
import java.util.EnumMap

@Mod(HexamonCobblemon.MOD_ID)
object HexamonCobblemonNeoForge {
    private val permissionNodes: EnumMap<HexamonPermission, PermissionNode<Boolean>> =
        EnumMap<HexamonPermission, PermissionNode<Boolean>>(HexamonPermission::class.java).apply {
            for (perm in HexamonPermission.entries) {
                val namespace = perm.node.substringBefore('.')
                val path = perm.node.substringAfter('.')
                put(
                    perm,
                    PermissionNode(
                        namespace,
                        path,
                        PermissionTypes.BOOLEAN,
                        { player, _, _ -> player?.hasPermissions(perm.defaultOpLevel) ?: false }
                    )
                )
            }
        }

    init {
        MOD_BUS.addListener { event: RegisterPayloadHandlersEvent ->
            // The default main-thread handler runs on the logical side receiving the message.
            val registrar = event.registrar("1").optional()
            registrar.playBidirectional(TrainerPayload.TYPE, TrainerPayload.CODEC) { payload, context ->
                if (context.flow().isClientbound) {
                    NeoForgeTrainerClient.receive(payload, context)
                } else {
                    TrainerUi.receive(context.player() as ServerPlayer, payload.json)
                }
            }
        }
        NeoForge.EVENT_BUS.addListener { event: PermissionGatherEvent.Nodes ->
            event.addNodes(permissionNodes.values)
        }
        HexamonCobblemon.initialize(NeoForgePlatformAdapter)
    }

    private object NeoForgePlatformAdapter : HexamonPlatform {
        override val loaderName: String = "neoforge"

        override fun modVersion(): String =
            ModList
                .get()
                .getModContainerById(HexamonCobblemon.MOD_ID)
                .map { it.modInfo.version.toString() }
                .orElse("dev")

        override fun configDirectory(): Path = FMLPaths.CONFIGDIR.get()

        override fun gameDirectory(): Path = FMLPaths.GAMEDIR.get()

        override fun canSendUi(player: ServerPlayer): Boolean = player.connection.hasChannel(TrainerPayload.TYPE)

        override fun sendUi(
            player: ServerPlayer,
            json: String
        ) {
            if (canSendUi(player)) player.connection.send(TrainerPayload(json))
        }

        override fun hasPermission(
            source: CommandSourceStack,
            permission: HexamonPermission
        ): Boolean {
            val player = source.player
            val neoNode = permissionNodes[permission]
            return if (player != null && neoNode != null) {
                PermissionAPI.getPermission(player, neoNode)
            } else {
                source.hasPermission(permission.defaultOpLevel)
            }
        }

        override fun registerCommands(registrar: (CommandDispatcher<CommandSourceStack>) -> Unit) {
            NeoForge.EVENT_BUS.addListener { event: RegisterCommandsEvent ->
                registrar(event.dispatcher)
            }
        }

        override fun registerServerLifecycle(
            onStarted: (MinecraftServer) -> Unit,
            onStopping: (MinecraftServer) -> Unit
        ) {
            NeoForge.EVENT_BUS.addListener { event: ServerStartedEvent -> onStarted(event.server) }
            NeoForge.EVENT_BUS.addListener { event: ServerStoppingEvent -> onStopping(event.server) }
        }
    }
}
