import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    alias(libs.plugins.architectury)
    alias(libs.plugins.loom)
    alias(libs.plugins.shadow)
}

architectury {
    platformSetupLoomIde()
    neoForge()
}

loom {
    silentMojangMappingsLicense()
}

val common: Configuration by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
}
val shadowCommon: Configuration by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
}

configurations.named("compileClasspath") { extendsFrom(common) }
configurations.named("runtimeClasspath") { extendsFrom(common) }
configurations.named("developmentNeoForge") { extendsFrom(common) }

dependencies {
    minecraft(libs.minecraft)
    mappings(loom.officialMojangMappings())

    "neoForge"(libs.neoforge)
    implementation(libs.kotlinforforge)
    modImplementation(libs.cobblemon.neoforge)

    implementation(project(":core"))
    shadowCommon(project(":core")) {
        isTransitive = false
    }

    common(project(":common", configuration = "namedElements")) {
        isTransitive = false
    }
    shadowCommon(project(":common", configuration = "transformProductionNeoForge")) {
        isTransitive = false
    }
}

base {
    archivesName.set("${rootProject.property("mod_id")}-neoforge")
}

tasks.processResources {
    val props =
        mapOf(
            "version" to rootProject.version.toString(),
            "mod_id" to rootProject.property("mod_id").toString(),
            "mod_name" to rootProject.property("mod_name").toString(),
            "minecraft_version" to libs.versions.minecraft.get(),
            "neoforge_version" to libs.versions.neoforge.get(),
            "java_version" to rootProject.property("java_version").toString()
        )
    inputs.properties(props)
    filesMatching("META-INF/neoforge.mods.toml") {
        expand(props)
    }
}

tasks.named<ShadowJar>("shadowJar") {
    configurations = listOf(shadowCommon)
    archiveClassifier.set("dev-shadow")
    exclude("architectury.common.json")
}

tasks.remapJar {
    inputFile.set(tasks.named<ShadowJar>("shadowJar").flatMap { it.archiveFile })
    dependsOn(tasks.named("shadowJar"))
    archiveClassifier.set(null as String?)
}

tasks.jar {
    archiveClassifier.set("dev")
}
