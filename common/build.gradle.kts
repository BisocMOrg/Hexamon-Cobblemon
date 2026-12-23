plugins {
    alias(libs.plugins.architectury)
    alias(libs.plugins.loom)
}

architectury {
    common("fabric", "neoforge")
}

loom {
    silentMojangMappingsLicense()
}

dependencies {
    minecraft(libs.minecraft)
    mappings(loom.officialMojangMappings())

    modImplementation(libs.fabric.loader)
    modCompileOnly(libs.cobblemon.common)

    api(project(":core"))

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockk)
    testImplementation("org.ow2.asm:asm:9.8")
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.processResources {
    from(rootProject.file("LICENSE"))
}

// Platform jars bundle :common via transformProduction*, so remapping :common directly is unnecessary for assemble.
tasks.named("assemble") {
    setDependsOn(
        dependsOn.filterNot { (it as? TaskProvider<*>)?.name in setOf("remapJar", "remapSourcesJar") }
    )
}
