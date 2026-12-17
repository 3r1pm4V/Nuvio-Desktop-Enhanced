package com.nuvio.app.features.cloudstream

import com.nuvio.app.core.network.ServerConfigurationRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class Cs3HistoryConfig(val url: String, val key: String, val email: String)

internal object Cs3HistoryConfigs {
    private val json = Json { ignoreUnknownKeys = true }
    private val projectPattern = Regex("https://[a-z0-9]{20}\\.supabase\\.co")
    private val keyPattern = Regex("sb_publishable_[A-Za-z0-9_-]{20,200}")

    internal fun validated(url: String, key: String, email: String, officialUrl: String): Cs3HistoryConfig? {
        val endpoint = url.trim().trimEnd('/')
        val publicKey = key.trim()
        val address = email.trim()
        if (!projectPattern.matches(endpoint) || !keyPattern.matches(publicKey) ||
            endpoint.equals(officialUrl.trim().trimEnd('/'), ignoreCase = true) ||
            address.length !in 3..254 || address.any { it.isWhitespace() } ||
            address.count { it == '@' } != 1 || address.startsWith('@') || address.endsWith('@')) return null
        return Cs3HistoryConfig(endpoint, publicKey, address)
    }

    fun validate(url: String, key: String, email: String): Cs3HistoryConfig? =
        validated(url, key, email, ServerConfigurationRepository.active.value.backendUrl)

    internal fun encode(config: Cs3HistoryConfig): String = json.encodeToString(config)
    internal fun decode(payload: String): Cs3HistoryConfig? =
        runCatching { json.decodeFromString<Cs3HistoryConfig>(payload) }.getOrNull()

    fun load(scope: String): Cs3HistoryConfig? =
        runCatching { Cs3HistoryConfigStorage.load(scope)?.let(::decode) }.getOrNull()

    fun save(scope: String, config: Cs3HistoryConfig): Boolean =
        runCatching { Cs3HistoryConfigStorage.save(scope, encode(config)) }.getOrDefault(false)

    fun clear(scope: String): Boolean =
        runCatching { Cs3HistoryConfigStorage.clear(scope) }.getOrDefault(false)
}

// Only public connection settings are stored; never passwords or session tokens.
internal expect object Cs3HistoryConfigStorage {
    fun load(scope: String): String?
    fun save(scope: String, payload: String): Boolean
    fun clear(scope: String): Boolean
}
