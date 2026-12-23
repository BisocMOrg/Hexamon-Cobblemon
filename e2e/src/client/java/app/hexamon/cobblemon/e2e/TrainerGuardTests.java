package app.hexamon.cobblemon.e2e;

import app.hexamon.cobblemon.common.HexamonCobblemon;
import app.hexamon.cobblemon.common.binding.TrainerTravel;
import app.hexamon.cobblemon.common.command.HexamonCommand;
import app.hexamon.cobblemon.common.command.cqrs.RequestContext;
import app.hexamon.cobblemon.common.command.cqrs.commands.UnbindCommand;
import app.hexamon.cobblemon.common.permission.HexamonPermission;
import app.hexamon.cobblemon.common.platform.HexamonPlatform;
import com.cobblemon.mod.common.entity.npc.NPCEntity;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static app.hexamon.cobblemon.common.permission.HexamonPermission.ADMIN;
import static app.hexamon.cobblemon.common.permission.HexamonPermission.BIND;
import static app.hexamon.cobblemon.common.permission.HexamonPermission.INFO;
import static app.hexamon.cobblemon.common.permission.HexamonPermission.MODELS;
import static app.hexamon.cobblemon.common.permission.HexamonPermission.UNBIND;
import static app.hexamon.cobblemon.e2e.TrainerClientTest.check;

/** Exercise the chat fallback with a player who can use commands but has no editor installed. */
final class TrainerGuardTests {
    private TrainerGuardTests() {}

    static void run(ServerPlayer player, NPCEntity npc) {
        check(player.serverLevel().getServer().isSameThread(), "Guard tests require the server thread");
        chat(player, npc);
        travel(player, npc);
    }

    /** Fixture setup and teardown use the production dispatcher with only the two binding permissions. */
    static RequestContext bindingContext(ServerPlayer player) {
        var platform = new ChatProbe();
        platform.grants.add(BIND);
        platform.grants.add(UNBIND);
        return new RequestContext(player.createCommandSourceStack(), platform);
    }

    private static void chat(ServerPlayer player, NPCEntity npc) {
        var service = HexamonCobblemon.INSTANCE.bindingService();
        check(service.resolveForNpc(npc) == null, "Guard checks require an unbound trainer");
        var probe = new ChatProbe();
        var commands = new CommandDispatcher<CommandSourceStack>();
        HexamonCommand.INSTANCE.register(commands, probe);
        var source = player.createCommandSourceStack().withSource(probe);
        String target = "entity " + npc.getStringUUID();
        try {
            probe.denied(commands, source, "hexamon");
            probe.grants.add(BIND);
            probe.denied(commands, source, "hexamon models");
            bindSuggestions(commands, source);
            menus(commands, probe, player, source, target);
            modelLinks(commands, probe, source, target);
            check(service.resolveForNpc(npc) == null, "Browsing commands unexpectedly bound a trainer");
            probe.grants.clear();
            probe.grants.add(INFO);
            probe.channelChecked = false;
            probe.execute(commands, source, "hexamon", "Commands");
            check(probe.channelChecked, "Root command did not check UI support");
            probe.actions(Set.of("info " + target, "series status"), Set.of("series start", "series cancel"));
            probe.execute(commands, source, "hexamon info", "Cobblemon AI");
            probe.denied(commands, source, "hexamon bind");
            check(service.resolveForNpc(npc) == null, "Read-only bind changed state");

            probe.grants.add(BIND);
            probe.execute(commands, source, "hexamon", npc.getName().getString());
            check(probe.has("bind " + target, ClickEvent.Action.SUGGEST_COMMAND), "Bind should require review");
            probe.execute(commands, source, "hexamon bind hexamon-base auto off", "Bound");
            var binding = service.getExplicitNpcBinding(npc.getUUID());
            check(binding != null && "hexamon-base".equals(binding.getModelId()), "Wrong chat binding");
            probe.grants.remove(BIND);
            probe.execute(commands, source, "hexamon info " + target, "Individual binding");
            probe.denied(commands, source, "hexamon unbind " + target);
            check(binding.equals(service.getExplicitNpcBinding(npc.getUUID())), "Denied unbind changed state");
            probe.grants.clear();
            probe.grants.add(UNBIND);
            probe.denied(commands, source, "hexamon info");
            probe.execute(commands, source, "hexamon unbind " + target, "Cobblemon AI");
            check(service.resolveForNpc(npc) == null, "Chat unbind failed");
        } catch (CommandSyntaxException error) {
            throw new AssertionError("Chat command failed", error);
        } finally {
            if (service.getExplicitNpcBinding(npc.getUUID()) != null) {
                bindingContext(player).send(new UnbindCommand(TrainerFixture.liveTarget(npc)));
            }
        }
    }

    private static void menus(CommandDispatcher<CommandSourceStack> commands, ChatProbe probe, ServerPlayer player,
                              CommandSourceStack source, String target) throws CommandSyntaxException {
        var console = player.serverLevel().getServer().createCommandSourceStack().withSource(probe);
        probe.execute(commands, source, "hexamon help", "Commands");
        probe.actions(Set.of(), Set.of("bind " + target));
        probe.denied(commands, source, "hexamon capture on");
        probe.denied(commands, source, "hexamon series start");
        probe.execute(commands, console, "hexamon help", "/hexamon bind <target>");
        probe.consoleOnly();
        check(!probe.transcript().contains("/hexamon unbind") && !probe.transcript().contains("/hexamon reload"),
                "Bind-only console menu exposed unrelated commands");

        probe.grants.clear();
        probe.grants.add(ADMIN);
        probe.execute(commands, source, "hexamon help", "Commands");
        probe.actions(Set.of(), Set.of("reload", "capture on", "capture off"));
        probe.denied(commands, source, "hexamon bind");

        probe.grants.addAll(EnumSet.allOf(HexamonPermission.class));
        probe.execute(commands, source, "hexamon help", "Commands");
        probe.actions(Set.of("info " + target, "list", "models", "status", "series status"),
                Set.of("bind " + target, "unbind " + target, "series start", "series cancel",
                        "reload", "capture on", "capture off"));
        probe.checkSyntax(commands, source);

        float pitch = player.getXRot();
        try {
            player.setXRot(-90f);
            probe.execute(commands, source, "hexamon help", "Look at a trainer");
            probe.actions(Set.of("list", "models", "status", "series status"),
                    Set.of("info class ", "bind class ", "unbind class ", "series start", "series cancel",
                            "reload", "capture on", "capture off"));
        } finally {
            player.setXRot(pitch);
        }

        probe.channelChecked = false;
        probe.execute(commands, console, "hexamon", "Commands");
        probe.consoleOnly();
        check(!probe.channelChecked, "Console tried to open the player editor");
        for (String text : List.of("info <target>", "bind <target>", "unbind <target>", "list", "models",
                "status", "reload", "capture on", "capture off")) {
            check(probe.transcript().contains("/hexamon " + text), "Missing console command " + text);
        }
        check(!probe.transcript().contains("/hexamon series"), "Console offered player-only series commands");
        probe.denied(commands, console, "hexamon series status");
    }

    private static void modelLinks(CommandDispatcher<CommandSourceStack> commands, ChatProbe probe,
                                   CommandSourceStack source, String target) throws CommandSyntaxException {
        probe.grants.clear();
        probe.grants.add(MODELS);
        probe.execute(commands, source, "hexamon models", "Next");
        probe.actions(Set.of("models 2", "help"), Set.of());

        // Bind suggestions specify search explicitly, even when the server default happens to be off.
        probe.grants.add(BIND);
        String prefix = "bind " + target + " ";
        probe.execute(commands, source, "hexamon models", "Next");
        probe.actions(Set.of("models 2", "help"),
                Set.of(prefix + "almanac-3-glance auto off", prefix + "almanac-3-reflex auto off",
                        prefix + "c2 auto off", prefix + "hexamon-base auto off"));
        probe.checkSyntax(commands, source);
        probe.execute(commands, source, "hexamon models 2", "Previous");
        probe.actions(Set.of("models 1", "help"),
                Set.of(prefix + "random auto off", prefix + "simple-heuristics auto off", prefix + "uniform auto off"));
        probe.checkSyntax(commands, source);
    }

    /** Binding has its own permission. A user who cannot list models still needs usable completions. */
    private static void bindSuggestions(CommandDispatcher<CommandSourceStack> commands, CommandSourceStack source) {
        var models = suggestions(commands, source, "");
        var online = Set.of("hexamon-base", "almanac-3-glance", "almanac-3-reflex", "c2",
            "random", "simple-heuristics", "uniform");
        check(models.containsAll(online) && !models.contains("hexamon-max"), "Model suggestions " + models);
        var classes = suggestions(commands, source, "class cobblemon:");
        check(classes.contains("cobblemon:standard") && classes.contains(TrainerFixture.TYPE.toString()),
            "Missing trainer class suggestions " + classes);
        var formats = suggestions(commands, source, "almanac-3-glance ");
        check(formats.size() == 16 && formats.containsAll(Set.of("auto", TrainerFixture.VGC, "gen5vgc2013")),
            "Expected Auto and the fifteen fixture formats " + formats);
        var matching = suggestions(commands, source, "almanac-3-glance gen9vgc2025");
        check(matching.equals(Set.of(TrainerFixture.VGC, "gen9vgc2025regj")), "Wrong format prefix matches " + matching);
        check(suggestions(commands, source, "hexamon-max ").isEmpty(), "Offline model offered formats");
        check(suggestions(commands, source, "hexamon-base auto ").isEmpty(), "Base offered unsupported search");
        check(suggestions(commands, source, "almanac-3-glance unknownformat ").isEmpty(),
            "Unsupported format offered a search mode");
        var modes = suggestions(commands, source, "class cobblemon:standard almanac-3-glance auto ");
        check(modes.equals(Set.of("off", "full")), "Wrong Glance search suggestions " + modes);
    }

    private static Set<String> suggestions(CommandDispatcher<CommandSourceStack> commands, CommandSourceStack source,
                                           String arguments) {
        var parsed = commands.parse("hexamon bind " + arguments, source);
        // The catalog is already loaded, so suggestions should be available on this tick.
        var result = commands.getCompletionSuggestions(parsed).getNow(null);
        check(result != null, "Catalog completion unexpectedly deferred for " + arguments);
        return Set.copyOf(result.getList().stream().map(Suggestion::getText).toList());
    }

    private static void travel(ServerPlayer player, NPCEntity fixture) {
        ServerLevel home = player.serverLevel();
        ServerLevel destination = home.getServer().getLevel(Level.NETHER);
        check(destination != null && destination != home, "Expected an overworld and Nether");
        Vec3 start = player.position();
        Vec3 velocity = player.getDeltaMovement();
        float yaw = player.getYRot(), pitch = player.getXRot(), head = player.getYHeadRot(), body = player.yBodyRot;
        float fall = player.fallDistance;
        boolean grounded = player.onGround();

        // Prepare one chunk above the Nether roof before exercising the loaded-chunks-only travel helper.
        destination.getChunk(0, 0);
        check(destination.getChunkSource().getChunkNow(0, 0) != null, "Destination chunk was not ready");
        var floor = new BlockPos(8, 191, 8);
        var blocks = new ArrayList<BlockPos>();
        var trainer = new NPCEntity(destination);
        trainer.setNpc(fixture.getNpc());
        trainer.initialize(50);
        trainer.setNoAi(true);
        trainer.moveTo(8.5, 192, 8.5, 0, 0);
        try {
            for (BlockPos pos : BlockPos.betweenClosed(floor.offset(-2, 0, -2), floor.offset(2, 0, 2))) {
                check(destination.isEmptyBlock(pos), "Expected an empty test platform site");
                blocks.add(pos.immutable());
                destination.setBlock(pos, Blocks.MAGMA_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            check(destination.addFreshEntity(trainer), "Cannot spawn the travel test trainer");
            String unavailable = TrainerTravel.INSTANCE.visit(player, trainer);
            check(unavailable != null && unavailable.contains("No safe spot"), "Accepted a hazardous landing");
            check(player.serverLevel() == home && start.equals(player.position()), "Failed visit moved the player");

            var landing = floor.south(2);
            destination.setBlock(landing, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            String failure = TrainerTravel.INSTANCE.visit(player, trainer);
            check(failure == null, "Cross-dimension visit failed / " + failure);
            check(player.serverLevel() == destination && player.blockPosition().equals(landing.above()),
                    "Cross-dimension visit missed the only safe landing");
            var facing = trainer.getEyePosition().subtract(player.getEyePosition()).normalize();
            check(player.getLookAngle().dot(facing) > 0.99, "Player is facing away from the trainer");
        } finally {
            try {
                if (player.serverLevel() != home || !start.equals(player.position())) {
                    player.teleportTo(home, start.x, start.y, start.z, yaw, pitch);
                    player.setYHeadRot(head);
                    player.setYBodyRot(body);
                    player.setDeltaMovement(velocity);
                    player.setOnGround(grounded);
                    player.fallDistance = fall;
                }
            } finally {
                trainer.discard();
                for (var pos : blocks) destination.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        check(player.serverLevel() == home && player.position().equals(start)
                && player.getYRot() == yaw && player.getXRot() == pitch, "Visit did not restore the fixture");
    }

    private static final class ChatProbe implements HexamonPlatform, CommandSource {
        private final EnumSet<HexamonPermission> grants = EnumSet.noneOf(HexamonPermission.class);
        private final List<ClickEvent> links = new ArrayList<>();
        private final List<String> lines = new ArrayList<>();
        private boolean channelChecked;

        void execute(CommandDispatcher<CommandSourceStack> commands, CommandSourceStack source, String command,
                     String expected) throws CommandSyntaxException {
            lines.clear();
            links.clear();
            check(commands.execute(command, source) == 1, "Command failed / " + command + " / " + lines);
            check(lines.stream().anyMatch(line -> line.contains(expected)), "Missing feedback / " + command + " / " + lines);
        }

        void denied(CommandDispatcher<CommandSourceStack> commands, CommandSourceStack source, String command) {
            try {
                commands.execute(command, source);
                throw new AssertionError("Permission bypass / " + command);
            } catch (CommandSyntaxException expected) {
                // Brigadier excludes nodes whose permission predicate is false.
            }
        }

        boolean has(String command, ClickEvent.Action action) {
            return links.stream().anyMatch(link -> link.getAction() == action
                    && link.getValue().equals("/hexamon " + command));
        }

        String transcript() {
            return String.join("\n", lines);
        }

        void consoleOnly() {
            check(links.isEmpty(), "Console received interactive links " + links);
        }

        void actions(Set<String> immediate, Set<String> suggested) {
            for (String read : immediate) {
                check(has(read, ClickEvent.Action.RUN_COMMAND), "Missing navigation / " + read + " / " + links);
            }
            for (String edit : suggested) {
                check(has(edit, ClickEvent.Action.SUGGEST_COMMAND), "Missing review link / " + edit + " / " + links);
            }
            check(links.size() == immediate.size() + suggested.size(), "Unexpected chat actions " + links);
        }

        /** Ask Brigadier to parse the links. Executing them would change the trainer for the next test. */
        void checkSyntax(CommandDispatcher<CommandSourceStack> commands, CommandSourceStack source) {
            for (var link : links) {
                var parsed = commands.parse(link.getValue().substring(1), source);
                check(!parsed.getReader().canRead() && parsed.getContext().getCommand() != null,
                        "Generated link is not executable / " + link.getValue());
            }
        }

        private void collect(Component message) {
            var click = message.getStyle().getClickEvent();
            if (click != null) links.add(click);
            message.getSiblings().forEach(this::collect);
        }

        @Override public void sendSystemMessage(Component message) {
            lines.add(message.getString());
            collect(message);
        }

        @Override public boolean acceptsSuccess() { return true; }
        @Override public boolean acceptsFailure() { return true; }
        @Override public boolean shouldInformAdmins() { return false; }
        @Override public boolean hasPermission(CommandSourceStack source, HexamonPermission node) { return grants.contains(node); }
        @Override public boolean canSendUi(ServerPlayer player) { channelChecked = true; return false; }
        @Override public void sendUi(ServerPlayer player, String json) { throw new AssertionError("Unexpected UI payload"); }
        @Override public String getLoaderName() { return "test"; }
        @Override public String modVersion() { return "test"; }
        @Override public Path configDirectory() { throw new UnsupportedOperationException(); }
        @Override public Path gameDirectory() { throw new UnsupportedOperationException(); }
        @Override public void registerCommands(Function1<? super CommandDispatcher<CommandSourceStack>, Unit> register) {
            throw new UnsupportedOperationException();
        }
        @Override public void registerServerLifecycle(Function1<? super MinecraftServer, Unit> start,
                                                     Function1<? super MinecraftServer, Unit> stop) {
            throw new UnsupportedOperationException();
        }
    }
}
