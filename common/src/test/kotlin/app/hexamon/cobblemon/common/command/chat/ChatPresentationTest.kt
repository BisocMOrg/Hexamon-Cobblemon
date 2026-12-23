package app.hexamon.cobblemon.common.command.chat

import app.hexamon.cobblemon.common.command.HexamonCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.TrainerArgument.Companion.entityTarget
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommand
import app.hexamon.cobblemon.common.command.cqrs.queries.NpcInfoQuery
import app.hexamon.cobblemon.common.command.presentation.BindingLabel
import app.hexamon.cobblemon.common.command.presentation.DisplayText
import app.hexamon.cobblemon.common.command.presentation.selectableSearchModes
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.domain.ModelStatus
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import net.minecraft.network.chat.ClickEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class ChatPresentationTest {
    private val catalog = HexamonCommand.module.catalog

    @Test
    fun `only complete safe reads may run immediately`() {
        val reads = setOf("help", "status", "list", "models", "info", "info class", "series status")
        for (entry in catalog.entries) {
            val expected = if (entry.path in reads) ClickEvent.Action.RUN_COMMAND else ClickEvent.Action.SUGGEST_COMMAND
            assertEquals(expected, entry.clickAction(complete = true), entry.path)
            assertEquals(ClickEvent.Action.SUGGEST_COMMAND, entry.clickAction(complete = false), entry.path)
        }
    }

    @Test
    fun `menu order permissions and audience come from the registered requests`() {
        val player = catalog.visibleMenu(true) { true }
        assertEquals(
            listOf(
                "info",
                "bind",
                "unbind",
                "list",
                "models",
                "status",
                "series start",
                "series status",
                "series cancel",
                "reload",
                "capture on",
                "capture off"
            ),
            player.map { it.path }
        )
        val console = catalog.visibleMenu(false) { it == HexamonPermission.INFO }
        assertEquals(listOf("info"), console.map { it.path })
        val admin = catalog.visibleMenu(true) { it == HexamonPermission.ADMIN }
        assertEquals(listOf("reload", "capture on", "capture off"), admin.map { it.path })
        assertTrue(catalog.visibleMenu(true) { false }.isEmpty())
    }

    @Test
    fun `generated shortcuts preserve full identity and trailing spaces`() {
        val uuid = UUID.fromString("0f25c854-e183-49b4-b761-7f44cced04c7")
        val target = entityTarget(uuid)
        val inspect = catalog.destination(NpcInfoQuery::class.java)
        val bind = catalog.destination(BindCommand::class.java)
        assertEquals("/hexamon info entity $uuid", inspect.commandText(target))
        assertEquals("/hexamon info class ", inspect.commandText("class "))
        assertEquals("/hexamon bind $target ", bind.commandText("$target "))
        assertEquals(HexamonPermission.BIND, bind.access.permission)
    }

    @Test
    fun `search controls only offer meaningful modes from the selected available model`() {
        val standard =
            ModelInfo(
                id = "standard",
                displayName = "Standard",
                descriptor = "",
                summary = "",
                status = ModelStatus.AVAILABLE,
                tier = "",
                formatIds = listOf("gen9doublesou"),
                searchModes = listOf(SearchMode.OFF),
                defaultPolicy = PolicyMode.Default
            )
        val study = standard.copy(searchModes = listOf(SearchMode.OFF, SearchMode.FULL))
        assertTrue(null.selectableSearchModes().isEmpty())
        assertTrue(standard.selectableSearchModes().isEmpty())
        assertTrue(study.copy(status = ModelStatus.OFFLINE).selectableSearchModes().isEmpty())
        assertEquals(listOf(SearchMode.OFF, SearchMode.FULL), study.selectableSearchModes())
    }

    @Test
    fun `binding tooltips and console lines distinguish inherited settings from explicit choices`() {
        val settings = BindingLabel("focus", "Focus", "", "auto", "Auto", "off")
        val detail = ChatText.description(settings, NpcBinding(formatId = "auto"))
        assertEquals("Model  focus (default)\nFormat  auto\nSearch  off (default)", detail)
        assertEquals(
            "Model  focus (default)   /   Format  auto   /   Search  off (default)",
            ChatText.inlineDetail(detail)
        )
        val standard = ChatText.description(settings.copy(search = null), NpcBinding(modelId = "focus"))
        assertEquals("Model  focus\nFormat  auto (default)", standard)
    }

    @Test
    fun `trainer labels stay on one line and preserve supplementary characters`() {
        assertEquals("Gym trainer", DisplayText.label("  Gym\n  trainer "))
        assertEquals("A🐉…", DisplayText.label("A🐉BCD", limit = 3))
        assertEquals("A🐉B", DisplayText.label("A🐉B", limit = 3))
    }
}
