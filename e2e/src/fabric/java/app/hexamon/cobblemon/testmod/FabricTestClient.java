package app.hexamon.cobblemon.testmod;

import app.hexamon.cobblemon.common.network.TrainerPayload;
import app.hexamon.cobblemon.e2e.TrainerClientTest;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

public final class FabricTestClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        var trial = new TrainerClientTest(() -> ClientPlayNetworking.canSend(TrainerPayload.Companion.getTYPE()));
        ClientLifecycleEvents.CLIENT_STARTED.register(trial::start);
        ClientTickEvents.END_CLIENT_TICK.register(trial::tick);
        ServerTickEvents.END_SERVER_TICK.register(trial::serverTick);
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) trial.message(message);
        });
    }
}
