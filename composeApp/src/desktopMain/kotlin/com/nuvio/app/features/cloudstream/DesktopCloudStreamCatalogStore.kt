package com.nuvio.app.features.cloudstream

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.profiles.ProfileRepository
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Store a separate metadata snapshot for each account AND profile. */
internal fun desktopCloudStreamManager(userId: String, profileIndex: Int): CloudStreamCatalogManager {
    val scopeKey = sha256Hex("$userId:$profileIndex".encodeToByteArray())
    fun currentProfile(): Boolean {
        val auth = AuthRepository.state.value as? AuthState.Authenticated ?: return false
        val profile = ProfileRepository.state.value.activeProfile ?: return false
        return auth.userId == userId && profile.profileIndex == profileIndex &&
            (profile.userId.isBlank() || profile.userId == userId)
    }

    fun target() = DesktopStorage.rootDir.resolve("cs3-catalog").resolve("$scopeKey.json")

    return CloudStreamCatalogManager(
        read = {
            withContext(Dispatchers.IO) {
                check(currentProfile())
                val file = target()
                if (Files.exists(file)) {
                    require(Files.size(file) <= 16 * 1024 * 1024)
                    Files.readString(file)
                } else null
            }
        },
        write = { payload ->
            withContext(Dispatchers.IO) {
                check(currentProfile())
                val file = target()
                Files.createDirectories(file.parent)
                val temp = Files.createTempFile(file.parent, "catalog-", ".tmp")
                try {
                    Files.writeString(temp, payload)
                    check(currentProfile()) // discard work from a profile that was switched during refresh
                    try {
                        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    Files.deleteIfExists(temp)
                }
            }
        },
        fetch = DesktopCloudStreamCatalog::load,
        clock = System::currentTimeMillis,
    )
}
