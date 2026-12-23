package app.hexamon.cobblemon.common.command.cqrs

import app.hexamon.cobblemon.common.permission.HexamonPermission

/** Declares the permission for this request. Set [playersOnly] if the handler needs a live player. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
internal annotation class RequiresPermission(
    val value: HexamonPermission,
    val playersOnly: Boolean = false
)

/** Allows `/hexamon help` for anyone who can use at least one Hexamon feature. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
internal annotation class RequiresAnyPermission

internal class RequestAccess private constructor(
    val permission: HexamonPermission?,
    val playersOnly: Boolean
) {
    fun allows(
        isPlayer: Boolean,
        allowed: (HexamonPermission) -> Boolean
    ): Boolean {
        if (playersOnly && !isPlayer) return false
        return permission?.let(allowed) ?: HexamonPermission.entries.any(allowed)
    }

    companion object {
        fun from(type: Class<*>): RequestAccess {
            val rule = type.getAnnotation(RequiresPermission::class.java)
            val any = type.isAnnotationPresent(RequiresAnyPermission::class.java)
            check((rule != null) xor any) {
                "${type.name} must declare exactly one of @RequiresPermission or @RequiresAnyPermission"
            }
            return RequestAccess(rule?.value, rule?.playersOnly == true)
        }
    }
}
