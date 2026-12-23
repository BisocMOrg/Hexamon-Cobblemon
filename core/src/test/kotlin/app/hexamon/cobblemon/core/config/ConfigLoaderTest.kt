package app.hexamon.cobblemon.core.config

import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.SecretString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ConfigLoaderTest {
    @Test
    fun `creates default template and parses commented JSONC with missing key warning`(
        @TempDir dir: Path
    ) {
        val path = dir.resolve(ConfigLoader.CONFIG_FILE_NAME)
        val loaded = ConfigLoader.loadOrCreate(path, env = emptyMap())

        assertTrue(loaded.createdDefaultFile)
        assertTrue(Files.exists(path))
        val template = Files.readString(path)
        assertFalse(template.contains("origin"))
        assertFalse(template.contains("allow_insecure_http"))
        assertEquals("https://hexamon.app", loaded.config.api.origin)
        assertTrue(
            loaded.config.api.apiKey
                .isEmpty()
        )
        assertEquals(SearchMode.OFF, loaded.config.defaults.search)
        assertEquals(PolicyMode.Default, loaded.config.defaults.policy)
        assertTrue(loaded.warnings.any { it.contains("HEXAMON_API_KEY") })
    }

    @Test
    fun `legacy endpoint settings cannot redirect requests on startup or reload`(
        @TempDir dir: Path
    ) {
        val path = dir.resolve(ConfigLoader.CONFIG_FILE_NAME)
        Files.writeString(
            path,
            """{"api": {"origin": "http://127.0.0.1:8080", "allow_insecure_http": true, "request_timeout_ms": 900}}"""
        )
        val startup = ConfigLoader.loadOrCreate(path, env = emptyMap())
        assertEquals("https://hexamon.app", startup.config.api.origin)
        assertEquals(900L, startup.config.api.requestTimeoutMs)

        Files.writeString(path, """{"api": {"origin": "https://example.org"}}""")
        val reload = ConfigLoader.loadOrCreate(path, env = mapOf("HEXAMON_ORIGIN" to "https://example.net"))
        assertEquals("https://hexamon.app", reload.config.api.origin)
    }

    @Test
    fun `the environment key takes precedence without changing the destination or the file`(
        @TempDir dir: Path
    ) {
        val path = dir.resolve(ConfigLoader.CONFIG_FILE_NAME)
        val file = """{"api": {"api_key": "hxm_live_file"}}"""
        Files.writeString(path, file)
        val env = mapOf("HEXAMON_ORIGIN" to "http://localhost", HexamonConfig.ENV_API_KEY to "hxm_live_env")
        val loaded = ConfigLoader.loadOrCreate(path, env)
        val api = loaded.config.api

        assertFalse(loaded.createdDefaultFile)
        assertEquals("https://hexamon.app", api.origin)
        assertEquals(SecretString.of("hxm_live_env"), api.apiKey)
        assertEquals(SecretString.REDACTED, api.apiKey.toString())
        assertEquals(file, Files.readString(path))
        assertTrue(loaded.warnings.isEmpty())
        val persisted = ConfigLoader.loadOrCreate(path, env = emptyMap())
        assertEquals(SecretString.of("hxm_live_file"), persisted.config.api.apiKey)
    }

    @Test
    fun `rejects unsupported schema version and invalid sampled temperature`() {
        assertThrows(ConfigValidationException::class.java) {
            ConfigLoader.parseJsonc("""{"schema_version": 99}""")
        }
        assertThrows(ConfigValidationException::class.java) {
            ConfigLoader.parseJsonc(
                """{"schema_version": 1, "defaults": {"policy": "sampled", "temperature": 2.5}}"""
            )
        }
    }
}
