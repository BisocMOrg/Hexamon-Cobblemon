import com.diffplug.gradle.spotless.SpotlessExtension
import io.gitlab.arturbosch.detekt.Detekt
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.architectury)
    alias(libs.plugins.loom) apply false
    alias(libs.plugins.shadow) apply false
    alias(libs.plugins.spotless) apply false
    alias(libs.plugins.detekt) apply false
}

architectury {
    minecraft = libs.versions.minecraft.get()
}

apply(from = "e2e/game-tests.gradle")
apply(from = "e2e/dedicated.gradle")

allprojects {
    group = property("maven_group").toString()
    version = property("mod_version").toString()

    repositories {
        mavenCentral()
        maven("https://maven.impactdev.net/repository/development/")
        maven("https://maven.fabricmc.net/")
        maven("https://maven.architectury.dev/")
        maven("https://maven.neoforged.net/releases/")
        maven("https://thedarkcolour.github.io/KotlinForForge/")
        maven("https://oss.sonatype.org/content/repositories/snapshots/")
    }
}

// Stage only the two installable artifacts for this version, even if build/libs contains earlier previews.
val releaseName = "${property("mod_id")}-$version"
val releaseJars = listOf("fabric", "neoforge").map { loader ->
    project(":$loader").layout.buildDirectory.file("libs/${property("mod_id")}-$loader-$version.jar")
}

tasks.register<Sync>("stageRelease") {
    group = "distribution"
    description = "Check and collect both mod JARs, the license, changelog and gallery."
    dependsOn(":fabric:build", ":neoforge:build")
    into(layout.buildDirectory.dir("distributions/$releaseName"))
    from(releaseJars)
    from("common/src/main/resources/hexamon.png", "LICENSE", "CHANGELOG.md")
    from("docs/gallery") { into("gallery") }

    doFirst {
        val icon = rootProject.file("common/src/main/resources/hexamon.png").readBytes()
        for (archive in releaseJars) {
            val file = archive.get().asFile
            ZipFile(file).use { jar ->
                val metadata = if ("-fabric-" in file.name) {
                    "fabric.mod.json"
                } else {
                    "META-INF/neoforge.mods.toml"
                }
                fun content(path: String): ByteArray {
                    val entry = checkNotNull(jar.getEntry(path)) { "Missing $path in ${jar.name}" }
                    return jar.getInputStream(entry).use { it.readBytes() }
                }
                val descriptor = content(metadata).decodeToString()
                check(rootProject.version.toString() in descriptor && "hexamon.png" in descriptor)
                check("\"MIT-0\"" in descriptor) { "Incorrect license in $metadata" }
                check(content("hexamon.png").contentEquals(icon))
                check(content("LICENSE").contentEquals(rootProject.file("LICENSE").readBytes()))
                for (font in listOf("archivo", "jetbrains-mono")) {
                    check(content("assets/hexamon_cobblemon/font/$font-license.txt").isNotEmpty())
                }
                check(content("hexamon/vgc.json.gz").isNotEmpty())
                check(content("hexamon/NOTICE.txt").isNotEmpty())
                check(jar.getEntry("eula.txt") == null && jar.getEntry("hexamon_cobblemon.json") == null)
                val fixtureMixin = "mixins.hexamon-fixture.json"
                check(fixtureMixin !in descriptor && jar.getEntry(fixtureMixin) == null)
                val root = "app/hexamon/cobblemon/"
                val testPackages = listOf("e2e", "testmod").map { "$root$it/" }
                jar.entries().asSequence().forEach { entry ->
                    check(testPackages.none { entry.name.startsWith(it) }) { "Test code in ${file.name}: ${entry.name}" }
                }
                val config = content("${root}core/config/ConfigLoader.class").decodeToString()
                check("HEXAMON_ORIGIN" !in config && "allow_insecure_http" !in config)
                check("https://hexamon.app" in content("${root}core/config/ApiConfig.class").decodeToString())
            }
        }
    }
}

subprojects {
    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "com.diffplug.spotless")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    val javaVersion = rootProject.property("java_version").toString().toInt()

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(javaVersion))
        }
        withSourcesJar()
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(javaVersion)
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.fromTarget(javaVersion.toString()))
            allWarningsAsErrors.set(true)
            freeCompilerArgs.addAll(
                "-Xjsr305=strict",
                "-opt-in=kotlin.RequiresOptIn"
            )
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging {
            events = setOf(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
            exceptionFormat = TestExceptionFormat.FULL
            showStandardStreams = false
        }
    }

    extensions.configure<SpotlessExtension> {
        lineEndings = com.diffplug.spotless.LineEnding.UNIX
        kotlin {
            target("src/**/*.kt")
            ktlint("1.5.0").setEditorConfigPath(rootProject.file(".editorconfig"))
        }
        kotlinGradle {
            target("*.gradle.kts")
            ktlint("1.5.0").setEditorConfigPath(rootProject.file(".editorconfig"))
        }
    }

    tasks.withType<Detekt>().configureEach {
        jvmTarget = javaVersion.toString()
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        buildUponDefaultConfig = true
        parallel = true
    }
}
