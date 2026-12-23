package app.hexamon.cobblemon.common.command.brigadier

import app.hexamon.cobblemon.common.command.brigadier.routes.BrigadierRoute
import kotlin.reflect.KClass

/**
 * Adds a command under `/hexamon`. For `/hexamon list 2`, [path] is `list` and [route] reads the page
 * number. Leave [label] empty to keep it out of the menu.
 *
 * Set [runOnClick] for queries the player can run as they are. Edits open in the chat box for review.
 */
@Repeatable
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
internal annotation class SlashCommand(
    val path: String,
    val route: KClass<out BrigadierRoute<*, *>>,
    val label: String = "",
    val group: MenuGroup = MenuGroup.BROWSE,
    val order: Int = 0,
    val runOnClick: Boolean = false
)

/** Each group gets a row in the help menu. Trainer links include the NPC under the player's crosshair. */
internal enum class MenuGroup { TRAINER, BROWSE, SERIES, ADMIN }
