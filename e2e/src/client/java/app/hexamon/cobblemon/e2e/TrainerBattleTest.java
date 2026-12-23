package app.hexamon.cobblemon.e2e;

import app.hexamon.cobblemon.common.HexamonCobblemon;
import app.hexamon.cobblemon.common.battle.TrainerSeries;
import app.hexamon.cobblemon.core.session.FallbackReason;
import app.hexamon.cobblemon.core.session.MetricsSnapshot;
import com.cobblemon.mod.common.Cobblemon;
import com.cobblemon.mod.common.api.battles.model.BattleEndResult;
import com.cobblemon.mod.common.api.battles.model.PokemonBattle;
import com.cobblemon.mod.common.api.battles.model.actor.BattleActor;
import com.cobblemon.mod.common.api.moves.Moves;
import com.cobblemon.mod.common.api.pokemon.PokemonProperties;
import com.cobblemon.mod.common.api.storage.party.NPCPartyStore;
import com.cobblemon.mod.common.api.storage.party.PlayerPartyStore;
import com.cobblemon.mod.common.battles.BattleBuilder;
import com.cobblemon.mod.common.battles.BattleFormat;
import com.cobblemon.mod.common.battles.BattleRegistry;
import com.cobblemon.mod.common.battles.ErroredBattleStart;
import com.cobblemon.mod.common.battles.SuccessfulBattleStart;
import com.cobblemon.mod.common.entity.npc.NPCEntity;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.google.gson.JsonParser;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static app.hexamon.cobblemon.e2e.BattleChoices.*;

/** Real Showdown doubles, including both replacement paths and a best-of-three series. */
public final class TrainerBattleTest {
    private static final List<String> SCORES = List.of("0-1", "1-1", "1-2");
    private static final HexamonCobblemon MOD = HexamonCobblemon.INSTANCE;
    private PokemonBattle battle;
    private MetricsSnapshot baseline;
    private NPCPartyStore originalParty;
    private PlayerPartyStore playerParty;
    private List<Pokemon> additions = List.of();
    private boolean captureBefore;
    private int games;
    private int ticks;
    private int turns;
    private boolean replaced;

    public boolean tick(ServerPlayer player, NPCEntity npc) {
        if (games == SCORES.size()) return true;
        check(player.serverLevel().getServer().isSameThread(), "Battle test requires the server thread");
        try {
            if (battle == null) start(player, npc);
            if (++ticks > 1500) throw new AssertionError("Timed out waiting for " + summary() + " / " + metrics());
            if (battle.getEnded()) return finish(player, npc);
            BattleActor challenger = battle.getActor(player);
            BattleActor opponent = battle.getActor(npc);
            if (!challenger.getMustChoose() || challenger.getRequest() == null) return false;
            if (challenger.getRequest().getForceSwitch().contains(true)) {
                check(npcWins() && turns == 1 && !replaced, "Unexpected player replacement");
                checkReplacements(challenger);
                challenger.setActionResponses(legal(challenger, REPLACE));
                replaced = true;
            } else if (!opponent.getMustChoose() && !opponent.getResponses().isEmpty()) {
                playTurn(challenger, opponent);
            }
            return false;
        } catch (RuntimeException | Error failure) {
            try {
                if (battle != null && !battle.getEnded()) battle.stop();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            } finally {
                restore(npc);
            }
            throw failure;
        }
    }

    private boolean npcWins() {
        return games != 1;
    }

    private void start(ServerPlayer player, NPCEntity npc) {
        check(BattleRegistry.getBattleByParticipatingPlayer(player) == null && npc.getBattleIds().isEmpty(),
                "Participants are already battling");
        check(MOD.bindingService().getExplicitNpcBinding(npc.getUUID()) != null, "Expected an explicitly bound trainer");
        ticks = 0;
        turns = 0;
        replaced = false;
        baseline = metrics();
        captureBefore = MOD.statusSummary().getCaptureEnabled();
        originalParty = npc.getParty();
        playerParty = Cobblemon.INSTANCE.getStorage().getParty(player);
        for (int i = 0; i < 6; i++) check(playerParty.get(i) == null, "Expected an empty test party");
        MOD.setCaptureEnabled(true);
        additions = team(!npcWins());
        NPCPartyStore party = new NPCPartyStore(npc);
        var opponents = team(npcWins());
        for (int i = 0; i < 4; ++i) {
            playerParty.set(i, additions.get(i));
            party.set(i, opponents.get(i));
        }
        npc.setParty(party);
        BattleFormat doubles = BattleFormat.Companion.getGEN_9_DOUBLES();
        BattleFormat format = new BattleFormat(doubles.getMod(), doubles.getBattleType(), doubles.getRuleSet(), 9, 50);
        // Level adjustment uses a temporary party. Clone the player's team to preserve its original store.
        var result = BattleBuilder.INSTANCE.pvn(player, npc, null, format, true, true, playerParty);
        if (result instanceof ErroredBattleStart rejected) {
            StringBuilder message = new StringBuilder("Cobblemon rejected PvN");
            rejected.getErrors().forEach(error -> message.append(" / ").append(error.getMessageFor(player).getString()));
            throw new AssertionError(message);
        }
        battle = ((SuccessfulBattleStart) result).getBattle();
        check(battle.isPvN() && "p2".equals(battle.getActor(npc).getShowdownId()), "Expected NPC on side two");
    }

    // Fast Electric attackers face Water/Flying opponents. Each Thunderbolt hits a different 4x weakness.
    private static List<Pokemon> team(boolean attackers) {
        var species = attackers ? List.of("jolteon", "electrode", "kilowattrel", "regieleki")
                : List.of("wingull", "pelipper", "gyarados", "swanna");
        String stats = attackers ? " nature=modest special_attack_iv=31 special_attack_ev=252 speed_iv=31 speed_ev=252"
                : " nature=naive hp_iv=0 special_defence_iv=0 speed_iv=0";
        return species.stream().map(name -> {
            Pokemon pokemon = PokemonProperties.Companion.parse(name + " level=50" + stats).create();
            pokemon.getMoveSet().clear();
            pokemon.getMoveSet().setMove(0, Moves.getByName(attackers ? "thunderbolt" : "raindance").create());
            pokemon.heal();
            return pokemon;
        }).toList();
    }

    private void playTurn(BattleActor challenger, BattleActor opponent) {
        check(battle.getTurn() == turns + 1 && turns < 2, "Unexpected battle turn / " + summary());
        MetricsSnapshot now = metrics();
        int decisions = turns == 0 ? 1 : npcWins() ? 2 : 3;
        int fallbacks = turns == 1 && !npcWins() ? 1 : 0;
        check(now.getActiveSessions() == baseline.getActiveSessions() + 1, "Missing API session / " + now);
        check(now.getTotalDecisions() - baseline.getTotalDecisions() == decisions, "Decision count / " + now);
        check(now.getTotalFallbacks() - baseline.getTotalFallbacks() == fallbacks, "Fallback count / " + now);
        check(invalidChoices(now) - invalidChoices(baseline) == fallbacks, "Fallback reason / " + now);
        check(opponent.getResponses().equals(legal(opponent, npcWins() ? ATTACK : WEATHER)),
                "Incorrect NPC responses / " + opponent.getResponses());
        if (turns == 0 && games == 0) {
            check(MOD.reload() == null, "Reload interrupted an active battle");
            checkTargets(opponent);
        }
        if (turns == 1) {
            check(!npcWins() || replaced, "Missing player replacements");
            check(count("|faint|") == 2, "Expected two knockouts before turn two");
        }
        turns++;
        challenger.setActionResponses(legal(challenger, npcWins() ? WEATHER : ATTACK));
    }

    private boolean finish(ServerPlayer player, NPCEntity npc) {
        if (npc.getBattleIds().contains(battle.getBattleId())
                || metrics().getActiveSessions() != baseline.getActiveSessions()) return false;
        check(BattleRegistry.getBattleByParticipatingPlayer(player) == null, "Battle registration leaked");
        check(turns == 2 && battle.getEndResult() == BattleEndResult.VICTORY, "Incomplete game / " + summary());
        var winner = npcWins() ? battle.getActor(npc) : battle.getActor(player);
        var loser = npcWins() ? battle.getActor(player) : battle.getActor(npc);
        check(battle.getWinners().equals(List.of(winner)) && battle.getLosers().equals(List.of(loser)), "Wrong winner");
        check(count("|faint|") == 4, "Expected four knockouts");
        for (String slot : List.of("a", "b")) {
            check(count("|move|" + winner.getShowdownId() + slot + ":") == 2, "Missing attack from " + slot);
            // Showdown emits private and public copies of a switch, with different health detail.
            String prefix = "|switch|" + loser.getShowdownId() + slot + ":";
            long entrants = battle.getShowdownMessages().stream().flatMap(String::lines)
                    .filter(s -> s.startsWith(prefix)).map(s -> s.split("\\|", 4)[2]).distinct().count();
            check(entrants == 2, "Missing replacement in " + slot);
        }
        // The battle can end before the writer has finished saving the last turn.
        var status = MOD.statusSummary();
        if (status.getPendingCaptures() != 0) return false;
        check(status.getDroppedCaptures() == 0 && status.getFailedCaptures() == 0, "Lost battle transcripts");
        verifyCapture(player, npc);
        String score = TrainerSeries.INSTANCE.score(player, npc);
        check(SCORES.get(games).equals(score), "Unexpected series score / " + score);
        LoggerFactory.getLogger(TrainerBattleTest.class).info("PvN game {} complete, score {}", games + 1, score);
        restore(npc);
        battle = null;
        games++;
        return games == SCORES.size();
    }

    private long count(String prefix) {
        return battle.getShowdownMessages().stream().flatMap(String::lines).filter(s -> s.startsWith(prefix)).count();
    }

    private void verifyCapture(ServerPlayer player, NPCEntity npc) {
        var file = player.serverLevel().getServer().getServerDirectory().resolve("logs/hexamon_cobblemon/captures")
                .resolve(battle.getBattleId() + "-p2.jsonl");
        var expected = npcWins() ? List.of(ATTACK, ATTACK) : List.of(WEATHER, REPLACE, MISSING);
        try {
            var rows = Files.readAllLines(file);
            check(rows.size() == expected.size(), "Wrong number of captured decisions");
            for (int i = 0; i < rows.size(); ++i) {
                String row = rows.get(i);
                var frame = JsonParser.parseString(row).getAsJsonObject();
                check(frame.get("sequence").getAsInt() == i + 1 && !frame.getAsJsonArray("lines").isEmpty(),
                        "Invalid capture sequence or empty update");
                check(frame.get("choice").getAsString().equals(expected.get(i)), "Unexpected captured decision");
                check(!row.contains(player.getStringUUID()) && !row.contains(npc.getStringUUID()),
                        "An actor UUID reached the capture");
            }
        } catch (IOException error) {
            throw new AssertionError("Missing battle capture", error);
        }
    }

    private void restore(NPCEntity npc) {
        if (playerParty == null) return;
        MOD.setCaptureEnabled(captureBefore);
        npc.setParty(originalParty);
        for (Pokemon pokemon : additions) playerParty.remove(pokemon);
        playerParty = null;
    }

    private static MetricsSnapshot metrics() {
        return MOD.statusSummary().getMetrics();
    }

    private static long invalidChoices(MetricsSnapshot metrics) {
        return metrics.getFallbacksByReason().getOrDefault(FallbackReason.INVALID_CHOICE, 0L);
    }

    public String summary() {
        if (games == SCORES.size()) return "PvN doubles 1-2, four KOs per game, validated API choices, fallback and captures";
        return "PvN game " + (games + 1) + ", turn " + (battle == null ? 0 : battle.getTurn()) + ", played " + turns;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
