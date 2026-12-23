import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    alias(libs.plugins.architectury)
    alias(libs.plugins.loom)
    alias(libs.plugins.shadow)
}

architectury {
    platformSetupLoomIde()
    fabric()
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
configurations.named("developmentFabric") { extendsFrom(common) }

dependencies {
    minecraft(libs.minecraft)
    mappings(loom.officialMojangMappings())

    modImplementation(libs.fabric.loader)
    modImplementation(libs.fabric.api)
    modImplementation(libs.fabric.kotlin)
    modCompileOnly(libs.fabric.permissions)
    modImplementation(libs.cobblemon.fabric) {
        exclude(group = "org.mongodb")
    }

    implementation(project(":core"))
    shadowCommon(project(":core")) {
        isTransitive = false
    }

    common(project(":common", configuration = "namedElements")) {
        isTransitive = false
    }
    shadowCommon(project(":common", configuration = "transformProductionFabric")) {
        isTransitive = false
    }
}

base {
    archivesName.set("${rootProject.property("mod_id")}-fabric")
}

tasks.processResources {
    val props =
        mapOf(
            "version" to rootProject.version.toString(),
            "mod_id" to rootProject.property("mod_id").toString(),
            "mod_name" to rootProject.property("mod_name").toString(),
            "minecraft_version" to libs.versions.minecraft.get(),
            "fabric_loader_version" to
                libs.versions.fabric.loader
                    .get(),
            "fabric_kotlin_version" to
                libs.versions.fabric.kotlin
                    .get(),
            "java_version" to rootProject.property("java_version").toString()
        )
    inputs.properties(props)
    filesMatching("fabric.mod.json") {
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
