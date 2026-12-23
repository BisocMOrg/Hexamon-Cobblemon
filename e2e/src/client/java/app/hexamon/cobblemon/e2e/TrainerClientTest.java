package app.hexamon.cobblemon.e2e;

import app.hexamon.cobblemon.common.HexamonCobblemon;
import app.hexamon.cobblemon.common.client.TrainerScreen;
import app.hexamon.cobblemon.core.config.ApiConfig;
import app.hexamon.cobblemon.core.domain.SecretString;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** If a step is waiting on the server, the client keeps rendering and tries again on the next tick. */
public final class TrainerClientTest {
    private static final Logger LOG = LoggerFactory.getLogger(TrainerClientTest.class);
    private static final String TEST_KEY = "hxm_test_e2e";
    private static final int TIMEOUT_SECONDS = 30;
    private final String worldName = "HexamonTest-" + UUID.randomUUID();
    private final Deque<Step> remaining = new ArrayDeque<>();
    private final BooleanSupplier channel;
    private volatile Step active;
    private volatile Throwable failure;
    private TrainerScenarios scenarios;
    private long started;
    private Path directory;
    private Path screenshots;
    private String runId;

    public TrainerClientTest(BooleanSupplier channel) {
        this.channel = channel;
    }

    public void start(Minecraft mc) {
        try {
            verifySandbox(mc);
            GLFW.glfwHideWindow(mc.getWindow().getWindow());
            scenarios = new TrainerScenarios(this, mc);
            waitFor("Title screen", 180, () -> mc.screen instanceof TitleScreen && mc.getOverlay() == null);
            run("Create a private flat world", () -> createWorld(mc));
            waitFor("Join the integrated server", 180, () -> mc.level != null && mc.player != null
                && mc.player.tickCount >= 30 && mc.getConnection() != null && mc.getOverlay() == null);
            run("Negotiate trainer payloads", () -> {
                check(mc.hasSingleplayerServer() && mc.isLocalServer(), "Expected an integrated local game");
                check(channel.getAsBoolean(), "Missing trainer channel");
            });
            scenarios.enqueue();
            next();
        } catch (Throwable t) {
            fail(mc, t);
        }
    }

    public void message(Component message) {
        try {
            if (active != null) scenarios.message(message);
        } catch (Throwable t) {
            failure = t;
        }
    }

    private void verifySandbox(Minecraft mc) throws IOException {
        runId = System.getProperty("hexamon.testRun", "");
        Path requested = Path.of(System.getProperty("hexamon.testDir", ""));
        check(!runId.isBlank() && requested.isAbsolute(), "Missing isolated game directory or test run ID");
        directory = requested.toRealPath();
        check(directory.equals(mc.gameDirectory.toPath().toRealPath()), "Unexpected game directory");
        check(!Files.exists(directory.resolve("success.txt")), "Refusing to reuse a previous success stamp");
        Path saves = directory.resolve("saves");
        if (Files.exists(saves)) {
            check(saves.toRealPath().equals(saves), "Unexpected saves link");
            try (var existing = Files.list(saves)) {
                check(existing.findAny().isEmpty(), "The test requires an empty saves directory");
            }
        }
        var api = HexamonCobblemon.INSTANCE.currentConfig().getApi();
        String origin = System.getenv("HEXAMON_ORIGIN");
        check(origin != null && origin.equals(api.getNormalizedOrigin()), "Test origin not applied");
        var uri = URI.create(origin);
        check(uri.getHost() != null && ApiConfig.Companion.isLoopbackHost(uri.getHost())
            && "http".equals(uri.getScheme()) && uri.getPort() > 0 && uri.getUserInfo() == null,
            "Expected an HTTP fixture on the loopback interface");
        check(TEST_KEY.equals(System.getenv("HEXAMON_API_KEY"))
            && SecretString.Companion.of(TEST_KEY).equals(api.getApiKey()), "Expected only the test API key");
        screenshots = Files.createDirectories(directory.resolve("screenshots"));
        check(screenshots.toRealPath().equals(screenshots), "Unexpected screenshot directory");
    }

    private void createWorld(Minecraft mc) {
        check(mc.level == null && !mc.hasSingleplayerServer(), "Cannot start in an active world");
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        var settings = new LevelSettings(worldName, GameType.CREATIVE, false, Difficulty.PEACEFUL,
            true, rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(worldName, settings, new WorldOptions(512L, false, false),
            access -> access.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT)
                .createWorldDimensions(), mc.screen);
    }

    @FunctionalInterface
    interface ServerCheck {
        boolean ready(ServerPlayer player) throws Exception;
    }

    private static final class Step {
        final String name;
        final int seconds;
        final BooleanSupplier client;
        final ServerCheck server;
        volatile boolean complete;

        Step(String name, int seconds, BooleanSupplier client, ServerCheck server) {
            this.name = name;
            this.seconds = seconds;
            this.client = client;
            this.server = server;
        }
    }

    void run(String name, Runnable action) {
        waitFor(name, () -> {
            action.run();
            return true;
        });
    }

    void waitFor(String name, BooleanSupplier condition) {
        waitFor(name, TIMEOUT_SECONDS, condition);
    }

    private void waitFor(String name, int seconds, BooleanSupplier condition) {
        remaining.add(new Step(name, seconds, condition, null));
    }

    void server(String name, ServerCheck condition) {
        server(name, TIMEOUT_SECONDS, condition);
    }

    void server(String name, int seconds, ServerCheck condition) {
        remaining.add(new Step(name, seconds, null, condition));
    }

    void capture(String name) {
        // Multiple ticks can run in the same frame. Wait for a render before reading the framebuffer.
        waitFor("Screenshot " + name, () -> {
            if (System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(450)) return false;
            screenshot(Minecraft.getInstance(), name);
            return true;
        });
    }

    private void screenshot(Minecraft mc, String name) {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(screenshots.resolve(name + ".png"));
        } catch (IOException e) {
            throw new IllegalStateException("Unable to save " + name, e);
        }
    }

    public void serverTick(MinecraftServer server) {
        Step step = active;
        if (step == null || step.server == null || step.complete || failure != null) return;
        try {
            check(server instanceof IntegratedServer local && !local.isPublished(), "Expected a private world");
            var save = server.getWorldPath(LevelResource.ROOT).toRealPath();
            check(save.equals(directory.resolve("saves").resolve(worldName)), "Unexpected world path");
            var players = server.getPlayerList().getPlayers();
            check(players.size() == 1, "Expected only the test player");
            step.complete = step.server.ready(players.getFirst());
        } catch (Throwable t) {
            failure = t;
        }
    }

    private void next() {
        started = System.nanoTime();
        active = remaining.pollFirst();
        if (active != null) LOG.info("Testing {}", active.name);
    }

    public void tick(Minecraft mc) {
        if (active == null) return;
        try {
            if (failure != null) throw failure;
            mc.getToasts().clear();
            if (System.nanoTime() - started > TimeUnit.SECONDS.toNanos(active.seconds)) {
                String screen = mc.screen == null ? "none" : mc.screen.getClass().getSimpleName();
                String notice = mc.screen instanceof TrainerScreen ui ? ui.getView$common().getNotice() : "";
                throw new AssertionError("Timeout on " + screen + " " + notice);
            }
            if (active.client != null) active.complete = active.client.getAsBoolean();
            if (!active.complete) return;
            Files.writeString(directory.resolve("steps.txt"), "PASS  " + active.name + System.lineSeparator(),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            next();
            if (active == null) {
                disconnect(mc);
                Files.writeString(directory.resolve("success.txt"), runId, StandardOpenOption.CREATE_NEW);
                LOG.info("All trainer scenarios passed");
                mc.stop();
            }
        } catch (Throwable t) {
            fail(mc, t);
        }
    }

    private void fail(Minecraft mc, Throwable t) {
        LOG.error("Test failed at {}", active == null ? "startup or shutdown" : active.name, t);
        try {
            if (screenshots != null) {
                Files.writeString(directory.resolve("steps.txt"), "FAIL  " +
                    (active == null ? "startup or shutdown" : active.name) + " — " + t + System.lineSeparator(),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            if (screenshots != null && active != null) screenshot(mc, "failure");
        } catch (IOException failureWritingReport) {
            LOG.error("Could not save test diagnostics", failureWritingReport);
        } finally {
            try {
                disconnect(mc);
            } finally {
                mc.stop();
            }
        }
    }

    private void disconnect(Minecraft mc) {
        active = null;
        if (mc.level != null && mc.hasSingleplayerServer()) {
            mc.level.disconnect();
            mc.disconnect();
        }
    }

    static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
