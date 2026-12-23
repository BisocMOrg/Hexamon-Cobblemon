package app.hexamon.cobblemon.common.discovery

import java.lang.reflect.Modifier
import java.net.JarURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.jar.JarFile

/** Enumerate a single mod's package without initializing handlers or searching the classpath. */
internal object ClassDiscovery {
    fun classes(anchor: Class<*>): List<Class<*>> {
        require(anchor.packageName.isNotEmpty()) { "Discovery requires a named package" }
        val prefix = anchor.packageName.replace('.', '/') + "/"
        val origin = source(anchor)
        val entries = entries(origin, prefix)
        check(classFile(anchor) in entries) { "Missing ${anchor.name} in its code source $origin" }
        return entries
            .asSequence()
            .filter { it.endsWith(".class") }
            .filterNot { it.endsWith("/package-info.class") || it.endsWith("/module-info.class") }
            .map { it.removeSuffix(".class").replace('/', '.') }
            .distinct()
            .sorted()
            .map { Class.forName(it, false, anchor.classLoader) }
            .filter { it.module === anchor.module && source(it) == origin }
            .toList()
    }

    /** Resolve Kotlin singletons and ordinary zero-argument implementations of the requested contract. */
    inline fun <reified T : Any> components(types: List<Class<*>>): List<T> =
        types.filter { T::class.java.isAssignableFrom(it) }.map { type ->
            val singleton =
                type.fields.firstOrNull {
                    it.name == "INSTANCE" && it.type == type && Modifier.isStatic(it.modifiers)
                }
            val instance = singleton?.get(null) ?: type.getConstructor().newInstance()
            T::class.java.cast(instance)
        }

    private fun classFile(type: Class<*>) = type.name.replace('.', '/') + ".class"

    private fun source(type: Class<*>): URI {
        val location = type.protectionDomain.codeSource?.location
        val origin =
            when (location?.protocol) {
                "file", "union", "jar" -> location.toURI()
                else -> resourceRoot(type)
            }
        // A transformed class can expose jar:file:...!/ while its neighbors have file:... as their source.
        return if (origin.scheme == "jar") {
            (origin.toURL().openConnection() as JarURLConnection).jarFileURL.toURI()
        } else {
            origin
        }
    }

    private fun resourceRoot(type: Class<*>): URI {
        // Some development class loaders define transformed classes without a CodeSource.
        val file = classFile(type)
        val resource = checkNotNull(type.getResource("/$file")) { "No class resource for ${type.name}" }
        val path = resource.toExternalForm()
        check(path.endsWith(file)) { "Unexpected class resource for ${type.name}: $path" }
        return URI.create(path.removeSuffix(file))
    }

    private fun entries(
        origin: URI,
        prefix: String
    ): List<String> {
        val root = Path.of(origin)
        if (Files.isRegularFile(root)) {
            return JarFile(root.toFile(), false, JarFile.OPEN_READ, Runtime.version()).use { jar ->
                jar
                    .versionedStream()
                    .map { it.name }
                    .filter { it.startsWith(prefix) }
                    .toList()
            }
        }

        // NeoForge's SecureJar union is a live, loader-owned NIO filesystem, just like a classes directory.
        return Files.walk(root.resolve(prefix)).use { files ->
            files
                .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                .map { root.relativize(it).joinToString("/") }
                .toList()
        }
    }
}
