package app.hexamon.cobblemon.testmod;

import app.hexamon.cobblemon.e2e.DedicatedTrainerTest;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

public final class FabricDedicatedTest implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        if (System.getProperty("hexamon.dedicatedRun") == null) return;
        var test = new DedicatedTrainerTest();
        ServerTickEvents.END_SERVER_TICK.register(test::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            test.stopped(server);
            // The development transformer keeps a non-daemon pool alive after Minecraft stops.
            // Exit only the isolated test JVM, after the server thread finishes. Gradle checks the stamp.
            Thread owner = Thread.currentThread();
            Thread.ofPlatform().daemon().start(() -> {
                try {
                    owner.join();
                    System.exit(0);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
        });
    }
}
