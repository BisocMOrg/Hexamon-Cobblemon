package app.hexamon.cobblemon.testmod;

import app.hexamon.cobblemon.common.network.TrainerPayload;
import app.hexamon.cobblemon.e2e.TrainerClientTest;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.util.FastColor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.gui.ModListScreen;
import net.neoforged.neoforge.client.gui.widget.ModListWidget;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = "hexamon_e2e", dist = Dist.CLIENT)
public final class NeoForgeTestClient {
    private static final Logger LOG = LoggerFactory.getLogger(NeoForgeTestClient.class);
    private final TrainerClientTest trial = new TrainerClientTest(() -> {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(TrainerPayload.Companion.getTYPE());
    });
    private final long startedAt = System.nanoTime();
    private boolean initialized;
    private boolean checked;
    private long selectedAt;
    private ModListWidget list;

    public NeoForgeTestClient() {
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> trial.serverTick(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ClientChatReceivedEvent.System event) -> {
            if (!event.isOverlay()) trial.message(event.getMessage());
        });
    }

    private void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!mc.isRunning()) return;
        if (!initialized) {
            initialized = true;
            trial.start(mc);
            return;
        }
        if (checked) {
            trial.tick(mc);
            return;
        }
        try {
            long now = System.nanoTime();
            if (now - startedAt > TimeUnit.SECONDS.toNanos(150)) {
                throw new IllegalStateException("Timed out checking the Hexamon mod list");
            }
            if (mc.getOverlay() != null) return;
            if (list == null) {
                if (!(mc.screen instanceof TitleScreen)) return;
                selectHexamon(mc);
                selectedAt = now;
                return;
            }
            if (now - selectedAt < TimeUnit.SECONDS.toNanos(1)) return;
            if (!(mc.screen instanceof ModListScreen screen)) {
                throw new IllegalStateException("Expected the NeoForge mod list");
            }
            captureLogo(mc);
            screen.onClose();
            list = null;
            checked = true;
        } catch (Exception failure) {
            LOG.error("NeoForge mod-list check failed", failure);
            mc.stop();
        }
    }

    private void selectHexamon(Minecraft mc) {
        var screen = new ModListScreen(mc.screen);
        mc.setScreen(screen);
        screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
            .findFirst().orElseThrow().setValue("Hexamon for Cobblemon");
        screen.tick();
        list = screen.children().stream().filter(ModListWidget.class::isInstance)
            .map(ModListWidget.class::cast).findFirst().orElseThrow();
        var entry = list.children().stream()
            .filter(row -> row.getInfo().getModId().equals("hexamon_cobblemon"))
            .findFirst().orElseThrow(() -> new IllegalStateException("Hexamon absent from NeoForge mod list"));
        if (entry.getInfo().getLogoFile().isEmpty()) {
            throw new IllegalStateException("Missing mod logo declaration");
        }
        screen.setSelected(entry);
        list.setSelected(entry);
    }

    private void captureLogo(Minecraft mc) throws IOException {
        var output = Files.createDirectories(mc.gameDirectory.toPath().resolve("screenshots"));
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(output.resolve("mod-list.png"));
            if (!hasEmblem(image, mc.getWindow().getGuiScale())) {
                throw new IllegalStateException("Hexamon emblem missing from the selected mod entry");
            }
        }
    }

    private boolean hasEmblem(NativeImage image, double scale) {
        // NeoForge draws a square logo in the first 50 GUI units of the details pane.
        // Require both the red accent and the light crest to distinguish it from text or the background.
        int accent = 0;
        int crest = 0;
        int left = (int) ((list.getRight() + 12) * scale);
        int top = (int) (10 * scale);
        int size = (int) (50 * scale);
        for (int y = top; y < Math.min(top + size, image.getHeight()); y++) {
            for (int x = left; x < Math.min(left + size, image.getWidth()); x++) {
                int pixel = image.getPixelRGBA(x, y);
                int r = FastColor.ABGR32.red(pixel);
                int g = FastColor.ABGR32.green(pixel);
                int b = FastColor.ABGR32.blue(pixel);
                if (r > 170 && g < 100 && b < 100) accent++;
                if (r > 210 && g > 210 && b > 210) crest++;
            }
        }
        return accent > 3 * scale * scale && crest > 40 * scale * scale;
    }
}
