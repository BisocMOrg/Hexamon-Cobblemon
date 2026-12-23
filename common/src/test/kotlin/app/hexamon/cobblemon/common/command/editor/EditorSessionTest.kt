package app.hexamon.cobblemon.common.command.editor

import app.hexamon.cobblemon.common.binding.BindingSource
import app.hexamon.cobblemon.common.binding.ResolvedNpcBinding
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequestDispatcher
import app.hexamon.cobblemon.common.network.TrainerAction
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import app.hexamon.cobblemon.core.domain.NpcBinding
import io.mockk.every
import io.mockk.mockk
import net.minecraft.commands.CommandSourceStack
import net.minecraft.resources.ResourceLocation
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EditorSessionTest {
    private val npcOverride = ResolvedNpcBinding(NpcBinding(modelId = "individual"), BindingSource.EXPLICIT_NPC, null)
    private val trainerClass = ResourceLocation.fromNamespaceAndPath("demo", "trainer")
    private val original = EditorBindings(npcOverride, trainerClass, NpcBinding(modelId = "inherited"))

    @Test
    fun `removing an override requires the exact class fallback shown to the player`() {
        val changed = original.copy(fallback = NpcBinding(modelId = "replacement"))
        val removed = original.copy(fallback = null)
        val otherClass = original.copy(classId = ResourceLocation.fromNamespaceAndPath("demo", "other"))
        assertTrue(original.matches(original.copy(), TrainerAction.REMOVE))
        assertFalse(original.matches(changed, TrainerAction.REMOVE))
        assertFalse(original.matches(removed, TrainerAction.REMOVE))
        assertFalse(removed.matches(original, TrainerAction.REMOVE))
        assertFalse(original.matches(otherClass, TrainerAction.REMOVE))
        assertTrue(original.matches(changed, TrainerAction.SAVE))
    }

    @Test
    fun `both writes reject a different effective binding`() {
        val stale = original.copy(effective = npcOverride.copy(binding = NpcBinding(modelId = "other")))
        assertFalse(original.matches(stale, TrainerAction.SAVE))
        assertFalse(original.matches(stale, TrainerAction.REMOVE))
    }

    @Test
    fun `a delegated source cannot give a recipient a view under different grants`() {
        val sender = mockk<CommandSourceStack>()
        val recipient = mockk<CommandSourceStack>()
        val platform = mockk<HexamonPlatform>()
        val context = RequestContext(sender, platform, RequestDispatcher(emptyList(), emptyList()))
        every { platform.hasPermission(sender, any()) } returns true
        every { platform.hasPermission(recipient, any()) } returns true
        assertTrue(context.matchesEditorAccess(recipient))
        every { platform.hasPermission(recipient, HexamonPermission.TELEPORT) } returns false
        assertFalse(context.matchesEditorAccess(recipient))
        every { platform.hasPermission(sender, HexamonPermission.TELEPORT) } returns false
        assertTrue(context.matchesEditorAccess(recipient))
        every { platform.hasPermission(sender, HexamonPermission.BIND) } returns false
        assertFalse(context.matchesEditorAccess(recipient))
    }
}
