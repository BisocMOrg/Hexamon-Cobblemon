package app.hexamon.cobblemon.core.client

import app.hexamon.cobblemon.core.config.ApiConfig
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.spyk

/** Route only this test client's requests to the HTTP server started by its test. */
internal fun HttpServer.loopbackConfig(config: ApiConfig): ApiConfig {
    require(address.address.hostAddress == "127.0.0.1" && address.port > 0)
    val localOrigin = "http://127.0.0.1:${address.port}"
    return spyk(config) { every { origin } returns localOrigin }
}
