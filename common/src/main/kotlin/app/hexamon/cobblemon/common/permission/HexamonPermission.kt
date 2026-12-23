package app.hexamon.cobblemon.common.permission

/**
 * Canonical permission nodes and vanilla operator level defaults for `/hexamon` commands.
 */
enum class HexamonPermission(
    val node: String,
    val defaultOpLevel: Int
) {
    BIND("hexamon.command.bind", 2),
    UNBIND("hexamon.command.unbind", 2),
    INFO("hexamon.command.info", 2),
    LIST("hexamon.command.list", 2),
    TELEPORT("hexamon.command.teleport", 2),
    MODELS("hexamon.command.models", 2),
    STATUS("hexamon.command.status", 2),
    ADMIN("hexamon.command.admin", 3)
}
