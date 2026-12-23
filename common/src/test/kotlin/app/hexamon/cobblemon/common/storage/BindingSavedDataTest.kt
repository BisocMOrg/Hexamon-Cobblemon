package app.hexamon.cobblemon.common.storage

import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import net.minecraft.nbt.CompoundTag
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BindingSavedDataTest {
    @Test
    fun `round-trips explicit and sampled NpcBinding via NBT codec`() {
        val original =
            NpcBinding(
                modelId = "hexamon-base",
                formatId = "gen9doublesou",
                searchMode = SearchMode.LIGHT,
                policyMode = PolicyMode.Sampled(0.75),
                targetElo = 1650,
                boundAtEpochMillis = 1_765_000_000_000L,
                boundByName = "Admin",
                lastKnownNpcLabel = "Champion Cynthia"
            )

        val encoded: CompoundTag = BindingSavedData.encodeBinding(original)
        val decoded: NpcBinding = BindingSavedData.decodeBinding(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun `round-trips minimal default NpcBinding preserving null overrides`() {
        val original =
            NpcBinding(
                boundAtEpochMillis = 42L,
                boundByName = "Console",
                lastKnownNpcLabel = "Ace Trainer"
            )

        val decoded = BindingSavedData.decodeBinding(BindingSavedData.encodeBinding(original))

        assertNull(decoded.modelId)
        assertNull(decoded.formatId)
        assertNull(decoded.searchMode)
        assertNull(decoded.policyMode)
        assertNull(decoded.targetElo)
        assertEquals(original, decoded)
    }
}
