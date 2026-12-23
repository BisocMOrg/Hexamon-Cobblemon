package app.hexamon.cobblemon.common.discovery

import app.hexamon.cobblemon.common.discovery.fixture.Anchor
import app.hexamon.cobblemon.common.discovery.fixture.Dormant
import app.hexamon.cobblemon.common.discovery.fixture.Sibling
import app.hexamon.cobblemon.common.discovery.fixture.subpackage.Child
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class ClassDiscoveryTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `classes directory includes child packages and nested classes without initialization`() {
        val types = listOf(Child::class.java, Anchor.Nested::class.java, Dormant::class.java, Anchor::class.java)
        for (type in types) {
            val file = type.name.replace('.', '/') + ".class"
            val output = directory.resolve(file)
            Files.createDirectories(output.parent)
            checkNotNull(type.getResourceAsStream("/$file")).use { Files.copy(it, output) }
        }
        URLClassLoader(arrayOf(directory.toUri().toURL()), ClassLoader.getPlatformClassLoader()).use { loader ->
            assertEquals(listOf("Anchor", "Nested", "Dormant", "Child"), discover(loader))
        }
    }

    @Test
    fun `jar entries need no directory records and another mod cannot contribute handlers`() {
        val ours =
            archive(
                "own mod.jar",
                Child::class.java,
                Dormant::class.java,
                Anchor.Nested::class.java,
                Anchor::class.java
            )
        val other = archive("other.jar", Sibling::class.java)
        URLClassLoader(arrayOf(ours, other), ClassLoader.getPlatformClassLoader()).use { loader ->
            assertEquals(listOf("Anchor", "Nested", "Dormant", "Child"), discover(loader))
        }
    }

    @Test
    fun `a shadowed class from another source is excluded even in the same loader`() {
        val ours = archive("ours.jar", Anchor::class.java, Sibling::class.java)
        val first = archive("earlier.jar", Sibling::class.java)
        URLClassLoader(arrayOf(first, ours), ClassLoader.getPlatformClassLoader()).use { loader ->
            assertEquals(listOf("Anchor"), discover(loader))
        }
    }

    @Test
    fun `transformed classes without a code source use the anchor class resource`() {
        val own = archive("remapped mod.jar", Child::class.java, Anchor::class.java)
        val other = archive("other.jar", Sibling::class.java)
        val loader =
            object : URLClassLoader(arrayOf(own, other), getPlatformClassLoader()) {
                override fun findClass(name: String): Class<*> {
                    if (name != Anchor::class.java.name) return super.findClass(name)
                    val file = name.replace('.', '/') + ".class"
                    val stream = getResourceAsStream(file) ?: throw ClassNotFoundException(name)
                    val bytes = stream.use { it.readBytes() }
                    return defineClass(name, bytes, 0, bytes.size)
                }
            }
        loader.use { assertEquals(listOf("Anchor", "Child"), discover(it)) }
    }

    private fun discover(loader: ClassLoader): List<String> {
        val anchor = Class.forName(Anchor::class.java.name, false, loader)
        return ClassDiscovery.classes(anchor).map { it.simpleName }
    }

    private fun archive(
        name: String,
        vararg classes: Class<*>
    ): URL {
        val path = directory.resolve(name)
        JarOutputStream(Files.newOutputStream(path)).use { jar ->
            for (type in classes) {
                val file = type.name.replace('.', '/') + ".class"
                jar.putNextEntry(JarEntry(file))
                checkNotNull(type.getResourceAsStream("/$file")).use { it.copyTo(jar) }
                jar.closeEntry()
            }
        }
        return path.toUri().toURL()
    }
}
