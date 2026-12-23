package app.hexamon.cobblemon.core.wire

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HexamonWireCodecTest {
    @Test
    fun `REST session problems require the matching HTTP status and code`() {
        val pairs = mapOf(404 to HexamonErrorCode.SESSION_NOT_FOUND, 409 to HexamonErrorCode.SEQUENCE_MISMATCH)
        for ((status, code) in pairs) {
            val body =
                """
                {"title":"Problem","status":$status,"detail":"The session needs attention","code":"${code.wireKey}",
                 "violations":[],"problems":[],"retry_after_seconds":0,"correlation_id":"unit-test"}
                """.trimIndent()
            val problem = HexamonWireCodec.decodeProblem(status, body, null)
            assertEquals(status, problem.httpStatus)
            assertEquals(code, problem.code)
            assertEquals("unit-test", problem.correlationId)
            assertEquals(code, decode(status, """{"code":"${code.wireKey}"}"""))
        }
    }

    @Test
    fun `plain unknown and unparseable errors never imply a recoverable session`() {
        val bodies =
            listOf(
                "",
                "<html>Conflict</html>",
                "{",
                "{}",
                """{"code":null}""",
                """{"code":"unknown_conflict"}""",
                """{"detail":"session_not_found or sequence_mismatch"}"""
            )
        for (body in bodies) {
            assertEquals(HexamonErrorCode.NOT_FOUND, decode(404, body), body)
            assertEquals(HexamonErrorCode.UNKNOWN, decode(409, body), body)
        }
        assertEquals(HexamonErrorCode.NOT_FOUND, decode(404, """{"code":"not_found"}"""))
        assertEquals(HexamonErrorCode.PRECONDITION_FAILED, decode(409, """{"code":"precondition_failed"}"""))
    }

    @Test
    fun `conflicting status fields or error codes fall back to the transport status`() {
        assertEquals(HexamonErrorCode.NOT_FOUND, decode(404, """{"code":"sequence_mismatch"}"""))
        assertEquals(HexamonErrorCode.UNKNOWN, decode(409, """{"code":"session_not_found"}"""))
        assertEquals(HexamonErrorCode.NOT_FOUND, decode(404, """{"status":409,"code":"session_not_found"}"""))
        assertEquals(HexamonErrorCode.UNKNOWN, decode(409, """{"status":404,"code":"sequence_mismatch"}"""))
        assertEquals(HexamonErrorCode.PERMISSION_DENIED, decode(403, """{"status":404,"code":"session_not_found"}"""))
        assertEquals(HexamonErrorCode.UNAVAILABLE, decode(503, """{"status":409,"code":"sequence_mismatch"}"""))
    }

    private fun decode(
        status: Int,
        body: String
    ): HexamonErrorCode = HexamonWireCodec.decodeProblem(status, body, null).code
}
