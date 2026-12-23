package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.client.HexamonApiException
import app.hexamon.cobblemon.core.wire.HexamonErrorCode

internal enum class SessionRecovery {
    ALREADY_GONE,
    CLOSE_BEFORE_REPLAY;

    companion object {
        /** Other errors share HTTP 404 and 409. Only the matching problem code justifies replaying this turn. */
        fun from(error: Throwable): SessionRecovery? {
            val problem = (error as? HexamonApiException)?.problem ?: return null
            return when {
                problem.httpStatus == 404 && problem.code == HexamonErrorCode.SESSION_NOT_FOUND -> ALREADY_GONE
                problem.httpStatus == 409 && problem.code == HexamonErrorCode.SEQUENCE_MISMATCH -> CLOSE_BEFORE_REPLAY
                else -> null
            }
        }
    }
}
