package app.hexamon.cobblemon.testmod;

import app.hexamon.cobblemon.e2e.DedicatedTrainerTest;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod(value = "hexamon_dedicated_test", dist = Dist.DEDICATED_SERVER)
public final class NeoForgeDedicatedTest {
    public NeoForgeDedicatedTest() {
        var test = new DedicatedTrainerTest();
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> test.tick(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> test.stopped(event.getServer()));
    }
}
