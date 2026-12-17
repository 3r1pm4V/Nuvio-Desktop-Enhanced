package com.nuvio.app.features.cloudstream

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// A refresh token is a credential. Never place it in public config, logs, or cloud sync.
@Serializable
private class SavedPrivateSession(val scope: String, val config: Cs3HistoryConfig, val refreshToken: String)

internal object Cs3PrivateSessions {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(scope: String, config: Cs3HistoryConfig): String? =
        runCatching {
            Cs3HistorySecretStorage.load(scope)?.let { decode(it, scope, config) }
        }.getOrNull()

    fun save(scope: String, config: Cs3HistoryConfig, token: String): Boolean =
        token.isNotBlank() && runCatching {
            Cs3HistorySecretStorage.save(scope, encode(scope, config, token))
        }.getOrDefault(false)

    fun clear(scope: String): Boolean =
        runCatching { Cs3HistorySecretStorage.clear(scope) }.getOrDefault(false)

    internal fun encode(scope: String, config: Cs3HistoryConfig, token: String): String =
        json.encodeToString(SavedPrivateSession(scope, config, token))

    internal fun decode(payload: String, scope: String, config: Cs3HistoryConfig): String? =
        runCatching { json.decodeFromString<SavedPrivateSession>(payload) }.getOrNull()
            ?.takeIf { it.scope == scope && it.config == config }
            ?.refreshToken?.takeIf { it.isNotBlank() }
}

internal expect object Cs3HistorySecretStorage {
    fun load(scope: String): String?
    fun save(scope: String, payload: String): Boolean
    fun clear(scope: String): Boolean
}
