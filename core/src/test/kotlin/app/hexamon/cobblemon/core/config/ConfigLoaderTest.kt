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
    fun `displayed origin omits credentials path query and fragment without changing the request URL`() {
        val url = "https://user:private@example.org:8443/private?key=secret#fragment"
        val api = ApiConfig(origin = url)
        assertEquals("https://example.org:8443", api.displayOrigin)
        assertEquals(url, api.normalizedOrigin)
        assertEquals("http://[::1]:8080", ApiConfig(origin = "http://[::1]:8080/").displayOrigin)
        val invalid = ApiConfig(origin = "https://example.org/bad secret").validateOriginPolicy()
        assertFalse((invalid as OriginPolicyResult.Invalid).reason.contains("secret"))
    }

    @Test
    fun `creates default template and parses commented JSONC with missing key warning`(
        @TempDir dir: Path
    ) {
        val path = dir.resolve(ConfigLoader.CONFIG_FILE_NAME)
        val loaded = ConfigLoader.loadOrCreate(path, env = emptyMap())

        assertTrue(loaded.createdDefaultFile)
        assertTrue(Files.exists(path))
        assertEquals("https://hexamon.app", loaded.config.api.normalizedOrigin)
        assertTrue(
            loaded.config.api.apiKey
                .isEmpty()
        )
        assertEquals(SearchMode.OFF, loaded.config.defaults.search)
        assertEquals(PolicyMode.Default, loaded.config.defaults.policy)
        assertTrue(loaded.warnings.any { it.contains("HEXAMON_API_KEY") })
    }

    @Test
    fun `environment variables override file origin and api key`(
        @TempDir dir: Path
    ) {
        val path = dir.resolve(ConfigLoader.CONFIG_FILE_NAME)
        ConfigLoader.loadOrCreate(path, env = emptyMap())

        val loaded =
            ConfigLoader.loadOrCreate(
                path,
                env =
                    mapOf(
                        HexamonConfig.ENV_ORIGIN to "http://127.0.0.1:8080/",
                        HexamonConfig.ENV_API_KEY to "hxm_live_abc_secret123"
                    )
            )

        assertFalse(loaded.createdDefaultFile)
        assertEquals("http://127.0.0.1:8080", loaded.config.api.normalizedOrigin)
        assertEquals(
            "hxm_live_abc_secret123",
            loaded.config.api.apiKey
                .exposeForAuthHeader()
        )
        assertEquals(
            SecretString.REDACTED,
            loaded.config.api.apiKey
                .toString()
        )
        assertFalse(
            loaded.config.api.apiKey
                .toString()
                .contains("secret123")
        )
        assertTrue(loaded.warnings.isEmpty())
    }

    @Test
    fun `refuses plain http for non-loopback host unless allow_insecure_http is true`() {
        val raw = """{"schema_version": 1, "api": {"origin": "http://api.example.com"}}"""
        assertThrows(ConfigValidationException::class.java) {
            ConfigLoader.parseJsonc(raw)
        }

        val allowed =
            """
            {
              "schema_version": 1,
              "api": {"origin": "http://api.example.com", "allow_insecure_http": true, "api_key": "hxm_live_k_s"}
            }
            """.trimIndent()
        val loaded = ConfigLoader.parseJsonc(allowed)
        assertTrue(loaded.warnings.any { it.contains("allow_insecure_http") })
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
