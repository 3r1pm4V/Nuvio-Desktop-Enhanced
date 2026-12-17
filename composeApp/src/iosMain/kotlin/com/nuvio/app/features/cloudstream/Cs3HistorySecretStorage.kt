package com.nuvio.app.features.cloudstream

// No plaintext fallback on platforms without a dedicated credential vault.
internal actual object Cs3HistorySecretStorage {
    actual fun load(scope: String): String? = null
    actual fun save(scope: String, payload: String): Boolean = false
    actual fun clear(scope: String): Boolean = true
}
