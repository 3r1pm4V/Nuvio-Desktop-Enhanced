package com.nuvio.app.features.cloudstream

import com.nuvio.app.core.storage.DesktopCache
import com.nuvio.app.core.storage.DesktopStorage
import com.sun.jna.platform.win32.Crypt32Util
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

internal actual object Cs3HistorySecretStorage {
    private val supported get() = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    private fun file(scope: String): Path {
        val name = MessageDigest.getInstance("SHA-256").digest(scope.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return DesktopStorage.rootDir.resolve("cs3-private-sessions").resolve("$name.dpapi")
    }

    @Synchronized
    actual fun load(scope: String): String? {
        if (!supported) return null
        val path = file(scope)
        if (!Files.exists(path)) return null
        return Crypt32Util.cryptUnprotectData(Files.readAllBytes(path)).toString(Charsets.UTF_8)
    }

    @Synchronized
    actual fun save(scope: String, payload: String): Boolean {
        if (!supported) return false
        val encrypted = Crypt32Util.cryptProtectData(payload.toByteArray(Charsets.UTF_8))
        DesktopCache.writeAtomically(file(scope)) { pending -> Files.write(pending, encrypted) }
        return true
    }

    @Synchronized
    actual fun clear(scope: String): Boolean {
        if (!supported) return true
        Files.deleteIfExists(file(scope))
        return !Files.exists(file(scope))
    }
}
