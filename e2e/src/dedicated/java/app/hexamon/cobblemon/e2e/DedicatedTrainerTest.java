package app.hexamon.cobblemon.e2e;

import app.hexamon.cobblemon.common.HexamonCobblemon;
import app.hexamon.cobblemon.core.domain.SearchMode;
import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;

/** Exercises the dedicated server's command queue with no player or client classes. */
public final class DedicatedTrainerTest {
    private static final Logger LOG = LoggerFactory.getLogger(DedicatedTrainerTest.class);
    private static final ResourceLocation TRAINER = ResourceLocation.fromNamespaceAndPath("cobblemon", "standard");
    private static final String REGULATION = "gen9vgc2025regi";
    private static final String MODEL = "almanac-3-glance";
    private final String runId = System.getProperty("hexamon.dedicatedRun", "");
    private Path directory;
    private long started;
    private boolean waitingForReload;
    private boolean stopping;
    private boolean passed;

    public void tick(MinecraftServer raw) {
        if (runId.isBlank() || stopping) return;
        try {
            if (!(raw instanceof DedicatedServer server)) throw new AssertionError("Expected a dedicated server");
            if (directory == null) verifySandbox(server);
            check(server.getPlayerCount() == 0, "Unexpected player in isolated server");
            var catalog = HexamonCobblemon.INSTANCE.catalogCache();
            check(catalog.lastError() == null, "Local catalog request failed");
            if (!catalog.isPopulated()) {
                check(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(30), "Catalog did not load");
                return;
            }
            check(catalog.current().getModels().size() == 8, "Expected the integration test catalog");
            if (!waitingForReload) {
                exerciseConsole(server);
                command(server, "reload", "Config reloaded");
                waitingForReload = true;
                return;
            }
            assertClassBinding();
            command(server, "unbind class " + TRAINER, "Unbound class");
            check(HexamonCobblemon.INSTANCE.bindingService().getClassBinding(TRAINER) == null, "Unbind failed");
            command(server, "info class " + TRAINER, "No class binding");
            passed = true;
        } catch (Throwable failure) {
            LOG.error("Dedicated trainer test failed", failure);
        }
        stopping = true;
        raw.halt(false);
    }

    /** Stamp only after a clean lifecycle shutdown, never on startup or timeout. */
    public void stopped(MinecraftServer server) {
        if (!passed || !stopping || !server.isDedicatedServer()) return;
        try {
            Files.writeString(directory.resolve("success.txt"), runId, StandardOpenOption.CREATE_NEW);
            LOG.info("Dedicated trainer commands and shutdown passed");
        } catch (IOException failure) {
            LOG.error("Failed to record dedicated test result", failure);
        }
    }

    private void verifySandbox(DedicatedServer server) throws IOException {
        Path requested = Path.of(System.getProperty("hexamon.dedicatedDir", ""));
        check(requested.isAbsolute(), "Missing dedicated test directory");
        Path game = requested.toRealPath();
        check(game.equals(server.getServerDirectory().toRealPath()), "Wrong server directory");
        var world = server.getWorldPath(LevelResource.ROOT).toRealPath();
        check(world.equals(game.resolve("hexamon-test")), "Wrong world directory");
        check("127.0.0.1".equals(server.getLocalIp()), "Server must bind to IPv4 loopback");
        var api = HexamonCobblemon.INSTANCE.currentConfig().getApi();
        URI origin = URI.create(api.getNormalizedOrigin());
        check("http".equals(origin.getScheme()) && "127.0.0.1".equals(origin.getHost())
            && origin.getPort() > 0, "Expected only a local catalog service");
        check(api.getApiKey().isEmpty(), "No credentials allowed in this test");
        check(!Files.exists(game.resolve("success.txt")), "Unexpected stale result");
        directory = game;
        started = System.nanoTime();
    }

    private void exerciseConsole(DedicatedServer server) throws IOException {
        var bindings = HexamonCobblemon.INSTANCE.bindingService();
        check(bindings.allClassBindings().isEmpty() && bindings.allNpcBindings().isEmpty(), "Non-empty test world");
        command(server, "", "Commands", "entity <selector>", "class <npc_class>");
        command(server, "status", "Missing API key");
        command(server, "models", MODEL);
        command(server, "bind", "Specify");
        command(server, "bind class " + TRAINER + " hexamon-base auto full", "does not support search");
        check(bindings.getClassBinding(TRAINER) == null, "Invalid binding changed world data");
        command(server, "bind class " + TRAINER + " " + MODEL + " " + REGULATION + " full",
            TRAINER.toString(), MODEL, REGULATION);
        assertClassBinding();
        command(server, "info class " + TRAINER, TRAINER.toString(), MODEL, REGULATION);
        command(server, "list", TRAINER.toString());
    }

    private static void assertClassBinding() {
        var binding = HexamonCobblemon.INSTANCE.bindingService().getClassBinding(TRAINER);
        check(binding != null && MODEL.equals(binding.getModelId()) && REGULATION.equals(binding.getFormatId())
            && binding.getSearchMode() == SearchMode.FULL, "Incorrect class binding");
    }

    private void command(DedicatedServer server, String arguments, String... expected) throws IOException {
        String line = ("hexamon " + arguments).stripTrailing();
        Console output = new Console();
        var source = server.createCommandSourceStack().withSource(output);
        check(!source.isPlayer(), "Commands must have a console source");
        server.handleConsoleInput(line, source);
        server.handleConsoleInputs();
        String reply = output.messages.toString();
        Files.writeString(directory.resolve("console.log"), "> " + line + "\n" + reply,
            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        for (String fragment : expected) {
            check(reply.contains(fragment), "Expected '" + fragment + "' from /" + line + ", received " + reply);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Console implements CommandSource {
        private final StringBuilder messages = new StringBuilder();

        @Override public void sendSystemMessage(Component message) {
            messages.append(message.getString()).append('\n');
        }

        @Override public boolean acceptsSuccess() { return true; }
        @Override public boolean acceptsFailure() { return true; }
        @Override public boolean shouldInformAdmins() { return false; }
    }
}
