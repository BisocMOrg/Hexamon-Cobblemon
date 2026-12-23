package app.hexamon.cobblemon.neoforge

import app.hexamon.cobblemon.common.client.TrainerScreen
import app.hexamon.cobblemon.common.network.TrainerPayload
import net.neoforged.neoforge.network.handling.IPayloadContext

/** Only referenced from the clientbound branch, keeping Screen off the dedicated server. */
internal object NeoForgeTrainerClient {
    fun receive(
        payload: TrainerPayload,
        context: IPayloadContext
    ) {
        TrainerScreen.receive(payload.json) { json ->
            if (json.length <= TrainerPayload.MAX_CHARS && context.connection().isConnected) {
                context.reply(TrainerPayload(json))
            }
        }
    }
}
