package com.nuvio.app.features.cloudstream

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

/** A single opaque classpath resource avoids nesting another live JVM in the jpackage image. */
internal object SkyCs3RuntimeBundle {
    private const val archiveResource = "/sky-cs3-bundle.zip"
    private const val hashResource = "/sky-cs3-bundle.sha256"
    private fun resource(name: String) = requireNotNull(javaClass.getResourceAsStream(name)) {
        "CS3 runtime not packaged"
    }
    private fun valid(dir: File, hash: String) =
        File(dir, ".complete").takeIf { it.isFile }?.readText() == hash &&
            File(dir, "runtime/bin/java.exe").isFile &&
            File(dir, "engine/engine-jvm.jar").isFile

    @Synchronized
    fun ensure(cache: File = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"),
        "NuvioEnhanced/cs3-engine-bundles")): File {
        val hash = resource(hashResource).bufferedReader().use { it.readText().trim() }
        require(hash.matches(Regex("[0-9a-f]{64}")))
        Files.createDirectories(cache.toPath())
        val target = File(cache, hash)
        RandomAccessFile(File(cache, "$hash.lock"), "rw").channel.use { channel ->
            channel.lock().use {
                if (valid(target, hash)) return target
                val stage = Files.createTempDirectory(cache.toPath(), "$hash-").toFile()
                val archive = File(stage, "bundle.zip")
                try {
                    resource(archiveResource).use { input ->
                        archive.outputStream().use { output -> input.copyTo(output) }
                    }
                    val digest = MessageDigest.getInstance("SHA-256")
                    archive.inputStream().buffered().use { input ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            digest.update(buffer, 0, read)
                        }
                    }
                    require(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == hash)
                    val image = File(stage, "image").apply { mkdirs() }
                    val root = image.toPath().toAbsolutePath().normalize()
                    ZipFile(archive).use { zip ->
                        require(zip.size() in 1..4000)
                        var total = 0L
                        val entries = zip.entries()
                        while (entries.hasMoreElements()) {
                            val entry = entries.nextElement()
                            require(entry.name.isNotBlank() && !entry.name.contains('\\') &&
                                !entry.name.contains(':') && !entry.name.startsWith('/'))
                            val output = root.resolve(entry.name).normalize()
                            require(output.startsWith(root) && output != root)
                            if (entry.isDirectory) Files.createDirectories(output)
                            else {
                                require(entry.size in 0..268_435_456L)
                                total += entry.size
                                require(total <= 536_870_912L)
                                Files.createDirectories(output.parent)
                                zip.getInputStream(entry).use { input ->
                                    Files.copy(input, output)
                                }
                            }
                        }
                    }
                    File(image, ".complete").writeText(hash)
                    require(valid(image, hash))
                    if (target.exists()) require(target.deleteRecursively())
                    try {
                        Files.move(image.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                        Files.move(image.toPath(), target.toPath())
                    }
                    return target
                } finally {
                    stage.deleteRecursively()
                }
            }
        }
    }
}
