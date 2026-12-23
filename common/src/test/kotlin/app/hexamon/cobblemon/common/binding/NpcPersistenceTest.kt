package app.hexamon.cobblemon.common.binding

import app.hexamon.cobblemon.common.storage.BindingSavedData
import app.hexamon.cobblemon.core.domain.NpcBinding
import net.minecraft.resources.ResourceLocation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class NpcPersistenceTest {
    private val data = BindingSavedData()
    private val manager = BindingManager { data }
    private val reader: BindingService = manager
    private val type = ResourceLocation.fromNamespaceAndPath("cobblemon", "standard")
    private val trainer = BindingTarget.Npc(UUID(0, 1), "Blue", type)
    private val default = BindingTarget.Class(type)

    @Test
    fun `the despawn check sees only UUID overrides while class defaults survive removal`() {
        val inherited = manager.bind(default, NpcBinding(modelId = "base"), "Admin")
        assertNull(reader.getExplicitNpcBinding(trainer.uuid))
        val saved = manager.bind(trainer, NpcBinding(modelId = "custom", boundByName = "forged"), "Editor")
        assertEquals("Editor", saved?.boundByName)
        assertEquals("Blue", saved?.lastKnownNpcLabel)
        assertEquals(saved, reader.getExplicitNpcBinding(trainer.uuid))
        assertNull(reader.getExplicitNpcBinding(UUID(0, 2)))
        assertEquals(UnbindResult.CLASS_RESTORED, manager.unbind(trainer))
        assertNull(reader.getExplicitNpcBinding(trainer.uuid))
        assertEquals(inherited, reader.getClassBinding(type))
        assertNull(manager.unbind(trainer))
        assertEquals(UnbindResult.CLASS_REMOVED, manager.unbind(default))
    }

    @Test
    fun `a saved snapshot cannot change when another interface edits the same trainer`() {
        manager.bind(trainer, NpcBinding(modelId = "base"), "Chat")
        val before = reader.allNpcBindings()
        manager.bind(trainer, NpcBinding(modelId = "custom"), "Editor")
        assertEquals("Chat", before[trainer.uuid]?.boundByName)
        assertEquals("Editor", reader.getExplicitNpcBinding(trainer.uuid)?.boundByName)
        assertEquals(UnbindResult.COBBLEMON_AI, manager.unbind(trainer))
    }

    @Test
    fun `unloaded NPCs and an unavailable world are distinct outcomes`() {
        val unloaded = trainer.copy(classId = null)
        manager.bind(unloaded, NpcBinding(), "Editor")
        assertEquals(UnbindResult.NPC_UNLOADED, manager.unbind(unloaded))
        val absent = BindingManager { null }
        assertNull(absent.bind(trainer, NpcBinding(), "Chat"))
        assertNull(absent.unbind(trainer))
    }
}
