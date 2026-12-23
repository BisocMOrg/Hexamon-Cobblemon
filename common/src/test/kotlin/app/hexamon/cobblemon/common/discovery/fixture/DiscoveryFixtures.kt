package app.hexamon.cobblemon.common.discovery.fixture

class Anchor {
    class Nested
}

class Sibling

object Dormant {
    init {
        throw AssertionError("Discovery initialized a handler")
    }
}
