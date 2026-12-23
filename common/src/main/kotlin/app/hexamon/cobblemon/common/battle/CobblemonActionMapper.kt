package app.hexamon.cobblemon.common.battle

import app.hexamon.cobblemon.core.domain.BattleGimmick
import app.hexamon.cobblemon.core.protocol.ParsedSlotChoice
import com.cobblemon.mod.common.api.battles.model.actor.BattleActor
import com.cobblemon.mod.common.battles.ActiveBattlePokemon
import com.cobblemon.mod.common.battles.DefaultActionResponse
import com.cobblemon.mod.common.battles.InBattleMove
import com.cobblemon.mod.common.battles.MoveActionResponse
import com.cobblemon.mod.common.battles.MoveTarget
import com.cobblemon.mod.common.battles.PassActionResponse
import com.cobblemon.mod.common.battles.ShowdownActionRequest
import com.cobblemon.mod.common.battles.ShowdownActionResponse
import com.cobblemon.mod.common.battles.ShowdownMoveset
import com.cobblemon.mod.common.battles.SwitchActionResponse
import com.cobblemon.mod.common.battles.Targetable
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

sealed interface ActionMappingResult {
    data class Valid(
        val responses: List<ShowdownActionResponse>
    ) : ActionMappingResult

    data class Invalid(
        val reason: String
    ) : ActionMappingResult
}

/**
 * A Showdown choice can parse correctly and still be illegal in the current battle. Check all
 * slots together before submitting anything. In doubles, for example, two otherwise legal switches
 * can both ask for the same Pokémon.
 */
object CobblemonActionMapper {
    fun mapAndValidate(
        actor: BattleActor,
        request: ShowdownActionRequest,
        parsedChoices: List<ParsedSlotChoice>
    ): ActionMappingResult {
        val expectedSlots = max(request.active?.size ?: 0, request.forceSwitch.size)
        if (expectedSlots <= 0) {
            return ActionMappingResult.Invalid("Request has zero actionable slots")
        }

        val aligned =
            alignChoices(parsedChoices, request, expectedSlots)
                ?: return ActionMappingResult.Invalid(
                    "Choice slot count (${parsedChoices.size}) does not match expected slots ($expectedSlots)"
                )

        return mapAllSlots(actor, request, aligned, expectedSlots)
    }

    private fun mapAllSlots(
        actor: BattleActor,
        request: ShowdownActionRequest,
        aligned: List<ParsedSlotChoice>,
        expectedSlots: Int
    ): ActionMappingResult {
        val responses = mutableListOf<ShowdownActionResponse>()
        val chosenSwitches = mutableSetOf<UUID>()
        val chosenGimmicks = mutableSetOf<String>()

        for (slotIndex in 0 until expectedSlots) {
            val slotOutcome =
                mapAndValidateSlot(
                    actor = actor,
                    request = request,
                    slotIndex = slotIndex,
                    choice = aligned[slotIndex],
                    chosenSwitches = chosenSwitches,
                    chosenGimmicks = chosenGimmicks
                )
            when (slotOutcome) {
                is SlotOutcome.Ok -> responses += slotOutcome.response
                is SlotOutcome.Err -> return ActionMappingResult.Invalid(slotOutcome.reason)
            }
        }
        return ActionMappingResult.Valid(responses)
    }

    private sealed interface SlotOutcome {
        data class Ok(
            val response: ShowdownActionResponse
        ) : SlotOutcome

        data class Err(
            val reason: String
        ) : SlotOutcome
    }

    private fun mapAndValidateSlot(
        actor: BattleActor,
        request: ShowdownActionRequest,
        slotIndex: Int,
        choice: ParsedSlotChoice,
        chosenSwitches: MutableSet<UUID>,
        chosenGimmicks: MutableSet<String>
    ): SlotOutcome {
        val activeMon =
            actor.activePokemon.getOrNull(slotIndex)
                ?: return SlotOutcome.Err("Missing activePokemon for slot $slotIndex")
        val moveset = request.active?.getOrNull(slotIndex)
        val forceSwitch = request.forceSwitch.getOrNull(slotIndex) ?: false

        val mapped =
            mapSlot(actor, request, activeMon, moveset, forceSwitch, choice)
                ?: return SlotOutcome.Err("Failed to map slot $slotIndex choice $choice")

        val validationError =
            validateMappedSlot(
                mapped = mapped,
                activeMon = activeMon,
                moveset = moveset,
                forceSwitch = forceSwitch,
                slotIndex = slotIndex,
                chosenSwitches = chosenSwitches,
                chosenGimmicks = chosenGimmicks
            )
        return if (validationError != null) {
            SlotOutcome.Err(validationError)
        } else {
            SlotOutcome.Ok(mapped)
        }
    }

    private fun validateMappedSlot(
        mapped: ShowdownActionResponse,
        activeMon: ActiveBattlePokemon,
        moveset: ShowdownMoveset?,
        forceSwitch: Boolean,
        slotIndex: Int,
        chosenSwitches: MutableSet<UUID>,
        chosenGimmicks: MutableSet<String>
    ): String? {
        if (!mapped.isValid(activeMon, moveset, forceSwitch)) {
            return "Cobblemon rejected mapped action $mapped for slot $slotIndex (forceSwitch=$forceSwitch)"
        }
        if (mapped is SwitchActionResponse && !chosenSwitches.add(mapped.newPokemonId)) {
            return "Duplicate switch target ${mapped.newPokemonId} across active slots"
        }
        if (mapped is MoveActionResponse) {
            val gimmick = mapped.gimmickID
            if (gimmick != null && !chosenGimmicks.add(gimmick)) {
                return "Duplicate gimmick '$gimmick' across active slots"
            }
        }
        return null
    }

    private fun alignChoices(
        parsed: List<ParsedSlotChoice>,
        request: ShowdownActionRequest,
        expectedSlots: Int
    ): List<ParsedSlotChoice>? {
        val secondSlotIdle = request.forceSwitch.getOrNull(1) != true && request.active?.getOrNull(1) == null
        return when {
            parsed.size == expectedSlots -> parsed
            parsed.size == 1 && parsed[0] is ParsedSlotChoice.Default ->
                List(expectedSlots) { ParsedSlotChoice.Default }
            parsed.size == 2 && expectedSlots == 1 && parsed[1] is ParsedSlotChoice.Pass ->
                listOf(parsed[0])
            parsed.size == 1 && expectedSlots == 2 && secondSlotIdle ->
                listOf(parsed[0], ParsedSlotChoice.Pass)
            else -> null
        }
    }

    private fun mapSlot(
        actor: BattleActor,
        request: ShowdownActionRequest,
        activeMon: ActiveBattlePokemon,
        moveset: ShowdownMoveset?,
        forceSwitch: Boolean,
        choice: ParsedSlotChoice
    ): ShowdownActionResponse? =
        when (choice) {
            ParsedSlotChoice.Pass -> PassActionResponse
            ParsedSlotChoice.Default -> DefaultActionResponse()
            is ParsedSlotChoice.Switch -> mapSwitch(request, choice)
            is ParsedSlotChoice.Move ->
                if (forceSwitch || moveset == null) {
                    null
                } else {
                    mapMove(actor, activeMon, moveset, choice)
                }
        }

    private fun mapSwitch(
        request: ShowdownActionRequest,
        choice: ParsedSlotChoice.Switch
    ): ShowdownActionResponse? {
        val partyMon = request.side?.pokemon?.getOrNull(choice.partySlot1Based - 1) ?: return null
        val targetUuid =
            try {
                partyMon.uuid
            } catch (_: Exception) {
                return null
            }
        return SwitchActionResponse(targetUuid)
    }

    private fun moveTarget(
        move: InBattleMove,
        moveset: ShowdownMoveset,
        choice: ParsedSlotChoice.Move
    ): MoveTarget? {
        val index = choice.moveSlot1Based - 1
        val gimmickId = choice.gimmick?.cobblemonId
        // Cobblemon can recognize a gimmick ID even when this Pokémon can't use it.
        if (gimmickId != null && moveset.getGimmicks().none { it.id == gimmickId }) return null
        return when {
            choice.gimmick == BattleGimmick.ZMOVE ->
                moveset.canZMove
                    ?.getOrNull(index)
                    ?.takeUnless { it.disabled }
                    ?.target
            choice.gimmick == BattleGimmick.DYNAMAX || moveset.hasActiveGimmick() ->
                moveset.maxMoves
                    ?.getOrNull(index)
                    ?.takeUnless { it.disabled }
                    ?.target
            else -> move.target.takeIf { move.canBeUsed() }
        }
    }

    private fun mapMove(
        actor: BattleActor,
        activeMon: ActiveBattlePokemon,
        moveset: ShowdownMoveset,
        choice: ParsedSlotChoice.Move
    ): MoveActionResponse? {
        val move = moveset.moves.getOrNull(choice.moveSlot1Based - 1) ?: return null
        val effectiveTarget = moveTarget(move, moveset, choice) ?: return null
        val availableTargets = effectiveTarget.targetList(activeMon)?.takeIf { it.isNotEmpty() }
        val requestedTarget = choice.targetDigit
        val targetPnx: String? =
            when {
                availableTargets == null && requestedTarget != null -> return null
                availableTargets == null -> null
                requestedTarget != null ->
                    resolveTargetPnx(actor, activeMon, availableTargets, requestedTarget) ?: return null
                availableTargets.size == 1 -> availableTargets.first().getPNX()
                else -> return null
            }

        return MoveActionResponse(
            moveName = move.id,
            targetPnx = targetPnx,
            gimmickID = choice.gimmick?.cobblemonId
        )
    }

    /** Showdown numbers targets relative to the acting Pokémon. Cobblemon needs the target's position ID. */
    private fun resolveTargetPnx(
        actor: BattleActor,
        activeMon: ActiveBattlePokemon,
        availableTargets: List<Targetable>,
        signedTarget: Int
    ): String? {
        val exactMatch =
            availableTargets.firstOrNull { candidate ->
                val digit =
                    candidate
                        .getSignedDigitRelativeTo(activeMon)
                        .toString()
                        .trim()
                        .removePrefix("+")
                        .toIntOrNull()
                digit == signedTarget
            }
        if (exactMatch != null) {
            return exactMatch.getPNX()
        }

        val sideList =
            if (signedTarget > 0) {
                actor.getSide().getOppositeSide().activePokemon
            } else {
                actor.getSide().activePokemon
            }
        val positional = sideList.getOrNull(abs(signedTarget) - 1) ?: return null
        return if (positional in availableTargets) positional.getPNX() else null
    }
}
