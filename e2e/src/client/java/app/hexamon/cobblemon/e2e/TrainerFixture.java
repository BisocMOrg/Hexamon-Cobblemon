package app.hexamon.cobblemon.e2e;

import app.hexamon.cobblemon.common.HexamonCobblemon;
import app.hexamon.cobblemon.common.binding.BindingService;
import app.hexamon.cobblemon.common.binding.BindingSource;
import app.hexamon.cobblemon.common.binding.BindingTarget;
import app.hexamon.cobblemon.common.binding.NpcTargetResolver;
import app.hexamon.cobblemon.common.binding.UnbindResult;
import app.hexamon.cobblemon.common.command.cqrs.RequestContext;
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommand;
import app.hexamon.cobblemon.common.command.cqrs.commands.UnbindCommand;
import app.hexamon.cobblemon.common.storage.BindingSavedData;
import app.hexamon.cobblemon.core.domain.NpcBinding;
import app.hexamon.cobblemon.core.domain.SearchMode;
import com.cobblemon.mod.common.api.npc.NPCClasses;
import com.cobblemon.mod.common.entity.npc.NPCEntity;
import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static app.hexamon.cobblemon.e2e.TrainerClientTest.check;
import static app.hexamon.cobblemon.e2e.TrainerGuardTests.bindingContext;

/** Only IDs cross to the client. All entity access and saved-data assertions run on the server. */
final class TrainerFixture {
    static final String VGC = "gen9vgc2025regi";
    static final ResourceLocation TYPE = ResourceLocation.fromNamespaceAndPath("cobblemon", "sacchi");
    private final BindingService service = HexamonCobblemon.INSTANCE.bindingService();
    private final BindingTarget.Npc scout = new BindingTarget.Npc(UUID.randomUUID(), "Scout Rowan", null);
    private final BindingTarget.Npc fisherTarget = new BindingTarget.Npc(UUID.randomUUID(), "Fisher Jules", null);
    final UUID fisher = fisherTarget.getUuid();
    UUID elise;
    int entityId;
    private NPCEntity npc;
    private NPCEntity arborist;
    private TrainerBattleTest battle;
    private boolean saveRequested;

    boolean spawn(ServerPlayer player) {
        check(player.hasPermissions(3), "Expected admin cheats in the isolated world");
        var level = player.serverLevel();
        int x = player.getBlockX(), z = player.getBlockZ();
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        level.setDayTime(5500L);
        player.teleportTo(level, x + 0.5, y, z + 0.5, 0f, 7f);
        npc = trainer(level, x + 0.5, y, z + 4.5, "Ranger Elise");
        entityId = npc.getId();
        elise = npc.getUUID();
        return true;
    }

    private static NPCEntity trainer(ServerLevel level, double x, double y, double z, String name) {
        var kind = NPCClasses.getByIdentifier(TYPE);
        check(kind != null, "Missing NPC class " + TYPE);
        var trainer = new NPCEntity(level);
        trainer.moveTo(x, y, z, 180f, 0f);
        trainer.setNpc(kind);
        trainer.initialize(50);
        trainer.setNoAi(true);
        trainer.setCustomName(Component.literal(name));
        trainer.setPersistenceRequired();
        trainer.setYHeadRot(180f);
        trainer.setYBodyRot(180f);
        check(level.addFreshEntity(trainer), "Could not add " + name);
        return trainer;
    }

    boolean aimed(ServerPlayer player) {
        return NpcTargetResolver.INSTANCE.findLookedAtNpc(player, 12.0) == npc;
    }

    boolean guardChecks(ServerPlayer player) {
        TrainerGuardTests.run(player, npc);
        return true;
    }

    boolean permissions(ServerPlayer player) {
        var root = player.getServer().getCommands().getDispatcher().getRoot().getChild("hexamon");
        var guest = player.getServer().createCommandSourceStack().withPermission(0);
        var operator = player.getServer().createCommandSourceStack().withPermission(2);
        check(!root.canUse(guest), "Ordinary player can access the trainer commands");
        check(root.getChild("bind").canUse(operator), "Level two operator cannot bind");
        check(!root.getChild("reload").canUse(operator), "Level two operator can reload");
        return true;
    }

    boolean unbound(ServerPlayer player) {
        check(service.resolveForNpc(npc) == null, "Invalid command created a binding");
        return true;
    }

    boolean inherited(String model) {
        var result = service.resolveForNpc(npc);
        check(result != null && result.getSource() == BindingSource.NPC_CLASS
            && model.equals(result.getBinding().getModelId()), "Unexpected class binding for Elise");
        return true;
    }

    boolean explicit(String model, SearchMode search, String format) {
        var binding = service.getExplicitNpcBinding(elise);
        check(binding != null && model.equals(binding.getModelId()) && binding.getSearchMode() == search
            && format.equals(binding.getFormatId()), "Incorrect explicit model, search, or format");
        return true;
    }

    boolean moveAway(ServerPlayer player) {
        arborist = trainer(player.serverLevel(), npc.getX() + 9, npc.getY(), npc.getZ() + 2, "Arborist Mei");
        var context = bindingContext(player);
        seed(context, liveTarget(arborist), "almanac-3-reflex");
        seed(context, fisherTarget, "hexamon-base");
        seed(context, scout, "simple-heuristics");
        player.teleportTo(player.serverLevel(), npc.getX(), npc.getY(), npc.getZ() - 16, 180f, 0f);
        return true;
    }

    static BindingTarget.Npc liveTarget(NPCEntity trainer) {
        return new BindingTarget.Npc(trainer.getUUID(), trainer.getName().getString(), trainer.getNpc().getId());
    }

    private static NpcBinding settings(String model) {
        return new NpcBinding(model, "auto", SearchMode.OFF, null, null, 0L, "", "");
    }

    private void seed(RequestContext context, BindingTarget.Npc target, String model) {
        var saved = context.send(new BindCommand(target, settings(model)));
        check(saved.equals(service.getExplicitNpcBinding(target.getUuid())), "Could not prepare " + target.getLabel());
    }

    boolean unloadedUpdate(ServerPlayer player) {
        var binding = service.getExplicitNpcBinding(fisher);
        check("almanac-3-reflex".equals(binding.getModelId()), "Unloaded edit was lost");
        check("Fisher Jules".equals(binding.getLastKnownNpcLabel()), "Lost unloaded trainer name");
        check(player.serverLevel().getEntity(fisher) == null, "Editing required a live entity");
        check("simple-heuristics".equals(service.getExplicitNpcBinding(scout.getUuid()).getModelId()), "Wrong offline row");
        return explicit("almanac-3-glance", SearchMode.FULL, "auto");
    }

    boolean remoteUpdate(ServerPlayer player) {
        check(player.distanceToSqr(npc) > 225, "Remote edit was within reach");
        return explicit("almanac-3-glance", SearchMode.FULL, VGC);
    }

    boolean readBackBindings(ServerPlayer player) throws IOException {
        var server = player.serverLevel().getServer();
        if (!saveRequested) {
            server.overworld().getDataStorage().save();
            saveRequested = true;
        }
        var path = server.getWorldPath(LevelResource.ROOT).resolve("data")
            .resolve(BindingSavedData.STORAGE_NAME + ".dat");
        // NeoForge publishes the new file asynchronously. Yield ticks while its write is pending.
        if (!Files.isRegularFile(path)) return false;
        var tag = NbtIo.readCompressed(path, NbtAccounter.create(4L * 1024 * 1024)).getCompound("data");
        var saved = BindingSavedData.Companion.load(tag, server.registryAccess());
        return saved.allNpcBindings().equals(service.allNpcBindings())
            && saved.allClassBindings().equals(service.allClassBindings());
    }

    boolean arrival(ServerPlayer player) {
        check(player.distanceToSqr(npc) <= 36, "Teleport missed the trainer");
        check(!player.getBoundingBox().intersects(npc.getBoundingBox()), "Player overlaps the trainer");
        check(Math.abs(player.getY() - npc.getY()) <= 1.0, "Unexpected height on the flat test plane");
        check(player.serverLevel().noCollision(player, player.getBoundingBox()), "Obstructed landing");
        return true;
    }

    boolean battle(ServerPlayer player) {
        if (battle == null) battle = new TrainerBattleTest();
        if (!battle.tick(player, npc)) return false;
        LoggerFactory.getLogger(TrainerBattleTest.class).info(battle.summary());
        return true;
    }

    boolean checkCapture(ServerPlayer player) throws IOException {
        var folder = Path.of(System.getProperty("hexamon.testDir"), "logs", "hexamon_cobblemon", "captures");
        try (var files = Files.list(folder)) {
            var captures = files.filter(p -> p.toString().endsWith(".jsonl")).toList();
            check(captures.size() == 3, "Expected three captured battles");
            for (Path capture : captures) {
                var turns = Files.readAllLines(capture);
                check(turns.size() == 2 || turns.size() == 3, "Expected two turns plus any forced switch");
                for (int i = 0; i < turns.size(); i++) {
                    String body = turns.get(i);
                    var row = JsonParser.parseString(body).getAsJsonObject();
                    check(row.get("sequence").getAsInt() == i + 1, "Wrong capture order");
                    check(row.getAsJsonArray("lines").size() > 0, "Empty battle capture");
                    check(!body.contains("hxm_test_e2e") && !body.contains(player.getStringUUID())
                        && !body.contains(player.getScoreboardName()), "Capture leaked account data");
                }
            }
        }
        return true;
    }

    boolean cleanup(ServerPlayer player) {
        unbound(player);
        var context = bindingContext(player);
        for (var target : List.of(liveTarget(arborist), fisherTarget, scout)) {
            context.send(new UnbindCommand(target));
            check(service.getExplicitNpcBinding(target.getUuid()) == null, "Could not remove " + target.getLabel());
        }
        arborist.discard();
        verifyPersistence(player);
        check(service.allNpcBindings().isEmpty() && service.allClassBindings().isEmpty(), "Bindings left over");
        npc.discard();
        return true;
    }

    private void verifyPersistence(ServerPlayer player) {
        var level = player.serverLevel();
        var type = ResourceLocation.fromNamespaceAndPath("cobblemon", "standard");
        var kind = NPCClasses.getByIdentifier(type);
        check(kind != null && kind.getCanDespawn(), "Expected standard NPCs to allow despawn");
        check(service.getClassBinding(type) == null, "The new world should have no standard class override");
        var probe = new NPCEntity(level);
        var sibling = new NPCEntity(level);
        var context = bindingContext(player);
        var group = new BindingTarget.Class(type);
        var individual = new BindingTarget.Npc(probe.getUUID(), "Despawn check", type);
        var binding = settings("hexamon-base");
        try {
            int offset = 0;
            for (var subject : List.of(probe, sibling)) {
                subject.moveTo(player.getX() + 5.0 + offset, player.getY(), player.getZ(), 0f, 0f);
                subject.setNpc(kind);
                subject.initialize(20);
                subject.setNoAi(true);
                check(level.addFreshEntity(subject), "Could not spawn standard NPC");
                check(!subject.isPersistenceRequired(), "Unbound standard NPC unexpectedly persistent");
                offset += 2;
            }
            context.send(new BindCommand(group, binding));
            check(service.resolveForNpc(probe).getSource() == BindingSource.NPC_CLASS, "Class binding not active");
            check(!probe.isPersistenceRequired() && !sibling.isPersistenceRequired(), "Class binding forced persistence");
            context.send(new BindCommand(individual, binding));
            check(probe.isPersistenceRequired(), "Explicitly bound NPC should be persistent");
            check(!sibling.isPersistenceRequired(), "Explicit binding affected another NPC of the same class");
            check(context.send(new UnbindCommand(individual)) == UnbindResult.CLASS_RESTORED,
                "Removing the override did not restore the class binding");
            check(service.resolveForNpc(probe).getSource() == BindingSource.NPC_CLASS, "No inherited class binding");
            check(!probe.isPersistenceRequired(), "Unbound NPC still persistent after reverting to class");
            check(context.send(new UnbindCommand(group)) == UnbindResult.CLASS_REMOVED, "Could not clear class override");
            check(!probe.isPersistenceRequired(), "Normally despawning NPC failed to revert");
            check(npc.isPersistenceRequired(), "Original persistence must remain after unbinding Elise");
        } finally {
            try {
                if (service.getExplicitNpcBinding(probe.getUUID()) != null) context.send(new UnbindCommand(individual));
                if (service.getClassBinding(type) != null) context.send(new UnbindCommand(group));
            } finally {
                probe.discard();
                sibling.discard();
            }
        }
    }
}
