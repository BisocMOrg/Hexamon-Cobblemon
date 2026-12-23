package app.hexamon.cobblemon.e2e;

import app.hexamon.cobblemon.common.battle.ActionMappingResult;
import app.hexamon.cobblemon.common.battle.CobblemonActionMapper;
import app.hexamon.cobblemon.core.protocol.ChoiceParseResult;
import app.hexamon.cobblemon.core.protocol.ChoiceParser;
import com.cobblemon.mod.common.api.battles.model.actor.BattleActor;
import com.cobblemon.mod.common.battles.InBattleGimmickMove;
import com.cobblemon.mod.common.battles.InBattleMove;
import com.cobblemon.mod.common.battles.MoveActionResponse;
import com.cobblemon.mod.common.battles.MoveTarget;
import com.cobblemon.mod.common.battles.ShowdownActionRequest;
import com.cobblemon.mod.common.battles.ShowdownActionResponse;
import com.cobblemon.mod.common.battles.ShowdownMoveset;
import com.cobblemon.mod.common.battles.SwitchActionResponse;

import java.util.List;

/** Probe the production validator without submitting the extra choices to Showdown. */
final class BattleChoices {
    static final String ATTACK = "move 1 1, move 1 2";
    static final String WEATHER = "move 1, move 1";
    static final String REPLACE = "switch 3, switch 4";
    static final String MISSING = "move 2, move 2";

    private BattleChoices() {}

    static List<ShowdownActionResponse> legal(BattleActor actor, String input) {
        return legal(actor, actor.getRequest(), input);
    }

    static void checkTargets(BattleActor npc) {
        var live = npc.getRequest();
        var moves = legal(npc, ATTACK);
        target(moves.get(0), "p1a");
        target(moves.get(1), "p1b");
        target(legal(npc, "move 1 -2, move 1 2").getFirst(), "p2b");
        reject(npc, live, "move 1 -1, move 1 2");
        reject(npc, live, WEATHER);
        reject(npc, live, MISSING);
        reject(npc, live, "move 1 1");
        reject(npc, live, "switch 1, move 1 2");
        reject(npc, live, "switch 3, switch 3");
        var swap = (SwitchActionResponse) legal(npc, "switch 3, move 1 2").getFirst();
        if (!swap.getNewPokemonId().equals(live.getSide().getPokemon().get(2).getUuid())) {
            throw new AssertionError("Wrong switch destination");
        }
        checkGimmicks(npc);
    }

    static void checkReplacements(BattleActor actor) {
        var request = actor.getRequest();
        if (!request.getForceSwitch().equals(List.of(true, true))) {
            throw new AssertionError("Expected two forced replacements");
        }
        reject(actor, request, WEATHER);
        reject(actor, request, "switch 3, switch 3");
        reject(actor, request, "switch 1, switch 2");
        var actions = legal(actor, REPLACE);
        for (int i = 0; i < 2; ++i) {
            var expected = request.getSide().getPokemon().get(i + 2).getUuid();
            if (!(actions.get(i) instanceof SwitchActionResponse swap) || !expected.equals(swap.getNewPokemonId())) {
                throw new AssertionError("Incorrect forced switch for slot " + i);
            }
        }
    }

    // Keep live actors and targeting, but use independent movesets to simulate different generation rules.
    private static void checkGimmicks(BattleActor actor) {
        ShowdownMoveset first = attackSlot();
        ShowdownMoveset second = attackSlot();
        var request = new ShowdownActionRequest(false, List.of(first, second), List.of(), false,
                actor.getRequest().getSide());
        var tera = "move 1 1 terastallize, move 1 2";
        reject(actor, request, tera);
        first.setCanTerastallize("Electric");
        second.setCanTerastallize("Electric");
        gimmick(actor, request, tera, "terastal");
        reject(actor, request, "move 1 1 terastallize, move 1 2 terastallize");
        first.setCanTerastallize(null);
        first.setCanMegaEvo(true);
        gimmick(actor, request, "move 1 1 mega, move 1 2", "mega");
        first.setCanMegaEvo(false);
        first.setCanUltraBurst(true);
        gimmick(actor, request, "move 1 1 ultra, move 1 2", "ultra");
        first.setCanUltraBurst(false);
        first.setCanDynamax(true);
        var variant = new InBattleGimmickMove();
        variant.setMove("Max Lightning");
        variant.setTarget(MoveTarget.normal);
        first.setMaxMoves(List.of(variant));
        first.setGimmickMapping();
        gimmick(actor, request, "move 1 1 dynamax, move 1 2", "max");
        first.setCanDynamax(false);
        first.setMaxMoves(null);
        variant.setMove("Gigavolt Havoc");
        first.setCanZMove(List.of(variant));
        first.setGimmickMapping();
        String z = "move 1 1 zmove, move 1 2";
        gimmick(actor, request, z, "zmove");
        variant.setDisabled(true);
        reject(actor, request, z);
        first.setTrapped(true);
        reject(actor, request, "switch 3, move 1 2");
        first.getMoves().getFirst().setDisabled(true);
        reject(actor, request, ATTACK);
    }

    private static ShowdownMoveset attackSlot() {
        var move = new InBattleMove();
        move.setMove("Thunderbolt");
        move.setId("thunderbolt");
        move.setTarget(MoveTarget.normal);
        var slot = new ShowdownMoveset();
        slot.setMoves(List.of(move));
        return slot;
    }

    private static void target(ShowdownActionResponse action, String pnx) {
        if (!(action instanceof MoveActionResponse move) || !pnx.equals(move.getTargetPnx())) {
            throw new AssertionError("Expected target " + pnx + ", got " + action);
        }
    }

    private static void gimmick(BattleActor actor, ShowdownActionRequest request, String input, String id) {
        var move = (MoveActionResponse) legal(actor, request, input).getFirst();
        if (!id.equals(move.getGimmickID())) throw new AssertionError("Expected " + id + ", got " + move);
    }

    private static List<ShowdownActionResponse> legal(BattleActor actor, ShowdownActionRequest request, String input) {
        var result = map(actor, request, input);
        if (result instanceof ActionMappingResult.Valid valid) return valid.getResponses();
        throw new AssertionError("Rejected " + input + " / " + result);
    }

    private static void reject(BattleActor actor, ShowdownActionRequest request, String input) {
        if (!(map(actor, request, input) instanceof ActionMappingResult.Invalid)) {
            throw new AssertionError("Accepted illegal choice " + input);
        }
    }

    private static ActionMappingResult map(BattleActor actor, ShowdownActionRequest request, String input) {
        var parsed = ChoiceParser.INSTANCE.parse(input);
        if (!(parsed instanceof ChoiceParseResult.Success success)) throw new AssertionError("Invalid syntax " + input);
        return CobblemonActionMapper.INSTANCE.mapAndValidate(actor, request, success.getChoices());
    }
}
