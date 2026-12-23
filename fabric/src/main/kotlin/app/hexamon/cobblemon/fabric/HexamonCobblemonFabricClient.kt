package app.hexamon.cobblemon.fabric

import app.hexamon.cobblemon.common.client.TrainerScreen
import app.hexamon.cobblemon.common.network.TrainerPayload
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking

object HexamonCobblemonFabricClient : ClientModInitializer {
    override fun onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(TrainerPayload.TYPE) { payload, context ->
            val sender = context.responseSender()
            TrainerScreen.receive(payload.json) { json ->
                if (json.length <= TrainerPayload.MAX_CHARS && ClientPlayNetworking.canSend(TrainerPayload.TYPE)) {
                    sender.sendPacket(TrainerPayload(json))
                }
            }
        }
    }
}
