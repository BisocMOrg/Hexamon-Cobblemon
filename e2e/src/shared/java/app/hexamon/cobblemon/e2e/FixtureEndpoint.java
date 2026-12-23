package app.hexamon.cobblemon.e2e;

import app.hexamon.cobblemon.common.HexamonCobblemon;
import app.hexamon.cobblemon.core.domain.SecretString;

public final class FixtureEndpoint {
    private FixtureEndpoint() {}

    /** Gradle supplies only the ephemeral port. A missing fixture must abort startup. */
    public static String origin() {
        int port = Integer.parseInt(System.getProperty("hexamon.fixturePort", "0"));
        if (port < 1 || port > 65535) throw new IllegalStateException("Invalid HTTP fixture port");
        return "http://127.0.0.1:" + port;
    }

    static void verify(String expectedKey) {
        var api = HexamonCobblemon.INSTANCE.currentConfig().getApi();
        if (!origin().equals(api.getOrigin())) throw new AssertionError("Test service is not active");
        String key = System.getenv("HEXAMON_API_KEY");
        if (!expectedKey.equals(key == null ? "" : key)
            || !SecretString.Companion.of(expectedKey).equals(api.getApiKey())) {
            throw new AssertionError("Unexpected API credentials in isolated game");
        }
    }
}
