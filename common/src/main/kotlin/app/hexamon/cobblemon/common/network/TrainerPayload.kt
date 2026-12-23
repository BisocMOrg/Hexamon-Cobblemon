package app.hexamon.cobblemon.common.network

import app.hexamon.cobblemon.common.HexamonCobblemon
import io.netty.buffer.ByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation

/**
 * The same channel carries a [TrainerView] to the client and a [TrainerRequest] back to the
 * server. The loader identifies the sender. [TrainerCodec.request] applies a smaller size limit
 * because a click only needs to describe an action on the page the player already has.
 */
data class TrainerPayload(
    val json: String
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<TrainerPayload> = TYPE

    companion object {
        // At three UTF-8 bytes per UTF-16 code unit, this still fits a 32 KiB serverbound packet.
        const val MAX_CHARS = 10_240
        val TYPE =
            CustomPacketPayload.Type<TrainerPayload>(
                ResourceLocation.fromNamespaceAndPath(HexamonCobblemon.MOD_ID, "trainer_ui_v1")
            )
        val CODEC: StreamCodec<ByteBuf, TrainerPayload> =
            ByteBufCodecs.stringUtf8(MAX_CHARS).map(::TrainerPayload, TrainerPayload::json)
    }
}
