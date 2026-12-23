package app.hexamon.cobblemon.e2e;

import app.hexamon.cobblemon.common.HexamonCobblemon;
import app.hexamon.cobblemon.common.client.TrainerScreen;
import app.hexamon.cobblemon.common.network.TrainerView;
import app.hexamon.cobblemon.core.domain.SearchMode;
import com.cobblemon.mod.common.entity.npc.NPCEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import static app.hexamon.cobblemon.e2e.TrainerClientTest.check;
import static app.hexamon.cobblemon.e2e.TrainerFixture.TYPE;
import static app.hexamon.cobblemon.e2e.TrainerFixture.VGC;

/** Exercises the command dispatcher, real screen widgets and negotiated payloads in a fresh world. */
final class TrainerScenarios {
    private static final String BASE = "Hexamon Base";
    private static final String GLANCE = "Almanac-3 Glance";
    private static final String BIND = "Bind Ranger Elise";
    private final TrainerClientTest test;
    private final Minecraft mc;
    private final TrainerFixture world = new TrainerFixture();
    private final ConcurrentLinkedQueue<String> messages = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<ClickEvent> links = new ConcurrentLinkedQueue<>();
    private Screen previous;

    TrainerScenarios(TrainerClientTest test, Minecraft mc) {
        this.test = test;
        this.mc = mc;
    }

    void message(Component message) {
        check(!message.getString().contains("hxm_test_e2e"), "Leaked API key into chat");
        messages.add(message.getString());
        collectLinks(message);
    }

    private void collectLinks(Component message) {
        var click = message.getStyle().getClickEvent();
        if (click != null) links.add(click);
        message.getSiblings().forEach(this::collectLinks);
    }

    private boolean link(String command, ClickEvent.Action type) {
        return links.stream().anyMatch(event -> event.getValue().equals("/hexamon " + command)
            && event.getAction() == type);
    }

    void enqueue() {
        test.server("Create a real trainer", world::spawn);
        test.server("Check command permissions", world::permissions);
        test.server("Target the trainer", world::aimed);
        test.waitFor("Replicate the trainer", () -> mc.level.getEntity(world.entityId) instanceof NPCEntity npc
            && world.elise.equals(npc.getUUID()));
        commands();
        checkStaleSave();
        editTrainer();
        browseBindings();
        manageTrainers();
        visitTrainer();
        feedback("capture on", "Transcript capture enabled");
        test.server("Target the series opponent", world::aimed);
        feedback("series start", "Best of three");
        feedback("series status", "0-0");
        test.server("Best-of-three doubles, switches, outcomes and fallback", 270, world::battle);
        feedback("series status", "1-2");
        feedback("series cancel", "Series cleared");
        test.server("Verify all three captures and privacy", world::checkCapture);
        feedback("capture off", "Transcript capture disabled");
        restoreTrainer();
    }

    private void commands() {
        feedback("capture on", "Transcript capture enabled");
        test.server("Capture enabled", p -> HexamonCobblemon.INSTANCE.statusSummary().getCaptureEnabled());
        feedback("capture off", "Transcript capture disabled");
        test.server("Capture disabled", p -> !HexamonCobblemon.INSTANCE.statusSummary().getCaptureEnabled());
        feedback("reload", "Config reloaded");
        test.server("Load test catalog", p -> {
            FixtureEndpoint.verify(TrainerClientTest.TEST_KEY);
            var cache = HexamonCobblemon.INSTANCE.catalogCache();
            check(cache.lastError() == null, "Catalog request failed");
            if (!cache.isPopulated()) return false;
            var catalog = cache.current();
            check(catalog.getModels().size() == 8 && catalog.getFormats().size() == 15, "Unexpected test catalog");
            return true;
        });
        feedback("models", "Next");
        test.waitFor("Clickable catalog navigation", () -> link("models 2", ClickEvent.Action.RUN_COMMAND));
        feedback("models 2", "Simple Heuristics");
        feedback("status", "Sessions");
        feedback("bind nonexistent", "Unknown model");
        feedback("bind hexamon-max", "currently offline");
        feedback("bind hexamon-base unknownformat", "does not support format");
        feedback("bind hexamon-base auto full", "does not support search");
        feedback("bind almanac-3-glance auto light", "does not support search");
        test.server("Rejected commands did not bind the trainer", world::unbound);
        test.server("Chat-only permissions, blocked and cross-dimension teleports", world::guardChecks);
        test.server("Return to the original trainer", world::aimed);
        bindClass("hexamon-base");
    }

    private void bindClass(String model) {
        feedback("bind class " + TYPE + " " + model + " auto off", "Bound class");
        test.server("Inherited " + model, p -> world.inherited(model));
    }

    private void checkStaleSave() {
        open();
        test.run("Inspect server health", () -> {
            press("Status");
            var rows = view().getStatus();
            check(rows.stream().anyMatch(r -> "Catalog".equals(r.getLabel())
                && r.getValue().contains("8 models") && r.getValue().contains("15 formats")), "Missing catalog");
            check(rows.stream().anyMatch(r -> "API key".equals(r.getLabel())
                && "Configured".equals(r.getValue())), "Wrong API status");
        });
        test.capture("world-status");
        test.run("Return to the inherited draft", () -> press("Trainer"));
        // Change the binding on the server without replacing the editor's outstanding token.
        bindClass("almanac-3-reflex");
        response("Reject a stale save", () -> press(BIND), true);
        test.run("Explain concurrent edit", () -> {
            check(view().getNotice().contains("Binding changed"), "Missing stale save message");
            mc.setScreen(null);
        });
        test.server("Preserve concurrent edit", p -> world.inherited("almanac-3-reflex"));
        bindClass("hexamon-base");
    }

    private void editTrainer() {
        open();
        test.run("Inspect inherited trainer", () -> {
            var target = view().getTarget();
            check(world.elise.toString().equals(target.getUuid()) && !target.getExplicit(), "Wrong trainer");
            check(!labels().contains("Study"), "Base advertised unsupported Study");
        });
        test.capture("world-inherited");
        test.run("Inspect offline model", () -> {
            press(BASE);
            press(">");
            check(!button("Hexamon Max").active, "Offline model can be selected");
        });
        test.capture("world-models");
        test.run("Choose Glance Study", () -> {
            press("<");
            press(GLANCE);
            press("Study");
        });
        test.capture("world-study");
        test.run("Return to Base", () -> {
            press(GLANCE);
            press(BASE);
            check(!labels().contains("Study"), "Base still shows Study");
        });
        submit(BIND);
        test.server("Switching models clears paid search", p -> world.explicit("hexamon-base", SearchMode.OFF, "auto"));
        test.capture("world-base");
        test.run("Select Glance and opt into Study", () -> {
            press(BASE);
            press(GLANCE);
            press("Study");
        });
        test.capture("world-editor");
        submit("Save changes");
        test.server("Save paid search", p -> world.explicit("almanac-3-glance", SearchMode.FULL, "auto"));
        test.capture("world-saved");
        test.run("Close the editor", () -> mc.setScreen(null));
    }

    private void browseBindings() {
        test.server("Seed loaded and unloaded bindings, then move outside reach", world::moveAway);
        test.waitFor("Client position outside reach", () -> distanceSquared() > 225);
        feedback("info", "Look at a trainer");
        feedback("list", "Fisher Jules");
        open();
        test.run("Check bindings without a trainer in view", () -> {
            check(view().getTarget() == null, "Expected no looked-at trainer");
            var page = view().getBindings();
            check(page.getTotal() == 5 && page.getRows().size() == 4, "Expected four trainers and a class");
            check(labels().stream().filter("Manage"::equals).count() == 4, "Expected four NPC controls");
            check(page.getRows().stream().filter(row -> row.getTeleport()).count() == 2, "Expected two live NPCs");
        });
        test.capture("world-bindings-all");
        submit(">");
        test.run("Check class-only page", () -> {
            var page = view().getBindings();
            check(page.getPage() == 2 && page.getRows().size() == 1, "Wrong page of bindings");
            check(page.getRows().getFirst().getUuid() == null, "Expected a class entry");
            check(!labels().contains("Manage") && !labels().contains("Teleport"), "Class row has NPC actions");
        });
        test.capture("world-bindings-classes");
        submit("<");
        search("Jules");
        test.run("Unloaded trainer actions", () -> {
            var rows = view().getBindings().getRows();
            check(rows.size() == 1 && world.fisher.toString().equals(rows.getFirst().getUuid()), "Wrong offline trainer");
            var row = rows.getFirst();
            check(row.getManage() && !row.getTeleport() && row.getLocation() == null, "Wrong unloaded actions");
            check(!button("Teleport").active, "Teleport enabled for unloaded trainer");
        });
        test.capture("world-unloaded-binding");
    }

    private void manageTrainers() {
        submit("Manage");
        test.run("Change unloaded trainer to Reflex", () -> {
            var target = view().getTarget();
            check(world.fisher.toString().equals(target.getUuid()) && target.getId() < 0, "Wrong unloaded trainer");
            press(BASE);
            press("Almanac-3 Reflex");
        });
        submit("Save changes");
        test.server("Verify only the unloaded trainer changed", world::unloadedUpdate);
        test.capture("world-unloaded-saved");
        test.run("Return to bindings", () -> press("Bindings"));
        search("Elise");
        test.run("Check server-side search", () -> {
            var rows = view().getBindings().getRows();
            check(rows.size() == 1 && world.elise.toString().equals(rows.getFirst().getUuid()), "Search mismatch");
            check(button("Manage").active && button("Teleport").active, "Missing live trainer actions");
        });
        test.capture("world-bindings");
        submit("Manage");
        test.run("Check remote Glance Study selection", () -> {
            var target = view().getTarget();
            check(target.getUuid().equals(world.elise.toString()) && target.getExplicit(), "Wrong managed NPC");
            check("almanac-3-glance".equals(target.getSelection().getModel())
                && "full".equals(target.getSelection().getSearch()), "Remote selection differs");
            check(!button("Save changes").active && button("Restore class").active, "Wrong remote permissions");
        });
        test.capture("world-remote");
        test.run("Open format picker", () -> press("Auto"));
        test.capture("world-formats");
        test.run("Change battle format", () -> press(view().getFormats().get(VGC)));
        submit("Save changes");
        test.server("Check remote format and search", world::remoteUpdate);
        test.server("Read the saved trainer and class bindings from disk", world::readBackBindings);
        test.capture("world-remote-saved");
    }

    private double distanceSquared() {
        var seen = mc.level.getEntity(world.entityId);
        return seen == null ? Double.NaN : mc.player.distanceToSqr(seen);
    }

    private void visitTrainer() {
        test.run("Request teleport", () -> {
            press("Bindings");
            press("Teleport");
        });
        test.capture("world-teleport");
        test.run("Confirm teleport", () -> {
            check(distanceSquared() > 225, "Moved without confirmation");
            press("Confirm");
        });
        test.waitFor("Arrive and close the editor", () -> mc.screen == null && distanceSquared() <= 36);
        test.server("Verify safe arrival", world::arrival);
        test.capture("world-arrived");
    }

    private void restoreTrainer() {
        test.run("Face the trainer again", () -> {
            mc.setScreen(null);
            var seen = mc.level.getEntity(world.entityId);
            mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, seen.getBoundingBox().getCenter());
        });
        test.server("Retarget after battle", world::aimed);
        open();
        test.run("Remove only the explicit binding", () -> {
            check(world.elise.toString().equals(view().getTarget().getUuid()), "Wrong trainer after teleport");
            press("Restore class");
        });
        submit("Confirm");
        test.server("Restore class inheritance", p -> world.inherited("hexamon-base"));
        test.capture("world-restored");
        test.run("Return to chat", () -> mc.setScreen(null));
        feedback("help", "Commands");
        test.waitFor("Read-only links run directly, edits require review", () ->
            link("info entity " + world.elise, ClickEvent.Action.RUN_COMMAND)
                && link("bind entity " + world.elise, ClickEvent.Action.SUGGEST_COMMAND)
                && link("unbind entity " + world.elise, ClickEvent.Action.SUGGEST_COMMAND));
        test.capture("chat-help");
        feedback("info", "Inherited from " + TYPE);
        test.capture("chat-info");
        feedback("unbind class " + TYPE, "Unbound class");
        test.server("Remove fixtures and verify NPC persistence", world::cleanup);
    }

    private void feedback(String command, String expected) {
        test.run("/hexamon " + command, () -> {
            messages.clear();
            links.clear();
            mc.gui.getChat().clearMessages(false);
            mc.getConnection().sendCommand("hexamon " + command);
        });
        test.waitFor("Chat containing " + expected, () -> messages.stream().anyMatch(m -> m.contains(expected)));
    }

    private void open() {
        response("Open /hexamon", () -> {
            mc.gui.getChat().clearMessages(false);
            mc.getConnection().sendCommand("hexamon");
        }, false);
    }

    private void submit(String label) {
        response(label, () -> press(label), false);
    }

    private void response(String label, Runnable action, boolean expectError) {
        test.run(label, () -> {
            previous = mc.screen;
            action.run();
        });
        test.waitFor("Server response to " + label, () -> {
            if (mc.screen == previous || !(mc.screen instanceof TrainerScreen)) return false;
            check(view().getError() == expectError, "Unexpected response to " + label + ": " + view().getNotice());
            previous = null;
            return true;
        });
    }

    private void search(String query) {
        response("Search " + query, () -> {
            var field = mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .findFirst().orElseThrow(() -> new AssertionError("Missing search field"));
            mc.screen.setFocused(field);
            field.setValue("");
            for (char ch : query.toCharArray()) check(field.charTyped(ch, 0), "Typing in search failed");
        }, false);
    }

    private TrainerView view() {
        return ((TrainerScreen) mc.screen).getView$common();
    }

    private List<String> labels() {
        return mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .map(b -> b.getMessage().getString()).toList();
    }

    private Button button(String label) {
        return mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(b -> b.getMessage().getString().equals(label)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing " + label + " in " + labels()));
    }

    private void press(String label) {
        var control = button(label);
        check(control.active, "Disabled button " + label);
        control.onPress();
    }
}
