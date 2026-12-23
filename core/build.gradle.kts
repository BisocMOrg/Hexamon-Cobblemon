plugins {
    `java-library`
}

dependencies {
    api(libs.gson)
    api(libs.slf4j.api)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockk)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}

// Separate, uncached verification. Keep credentials out of command lines and task inputs.
for ((name, mode) in mapOf("liveCheck" to "smoke", "liveFormatsCheck" to "formats", "liveMatrixCheck" to "matrix")) {
    tasks.register<JavaExec>(name) {
        group = "verification"
        description = "Exercise the hosted Hexamon API ($mode). Requires HEXAMON_API_KEY and consumes credits."
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("app.hexamon.cobblemon.core.live.LiveVerification")
        args(mode)
        doFirst {
            if (System.getenv("HEXAMON_API_KEY").isNullOrBlank()) {
                throw GradleException("Set HEXAMON_API_KEY before running live tests.")
            }
        }
    }
}

// Run the compatibility matrix against the same catalog used by the in-game loopback server.
tasks.processTestResources {
    from(rootProject.file("e2e/catalog.json"))
}
