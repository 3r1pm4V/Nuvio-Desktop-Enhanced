package com.nuvio.app.features.cloudstream

import com.nuvio.app.core.storage.DesktopCache
import com.nuvio.app.core.storage.DesktopStorage
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

internal actual object Cs3HistoryConfigStorage {
    private fun file(scope: String): Path {
        val name = Base64.getUrlEncoder().withoutPadding().encodeToString(scope.toByteArray(Charsets.UTF_8))
        return DesktopStorage.rootDir.resolve("cs3-history-config").resolve("$name.json")
    }

    actual fun load(scope: String): String? {
        val path = file(scope)
        return if (Files.exists(path)) Files.readString(path) else null
    }

    actual fun save(scope: String, payload: String): Boolean {
        DesktopCache.writeAtomically(file(scope)) { pending -> Files.writeString(pending, payload) }
        return true
    }

    actual fun clear(scope: String): Boolean {
        Files.deleteIfExists(file(scope))
        return true
    }
}
