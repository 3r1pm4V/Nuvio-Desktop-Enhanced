package com.nuvio.app.features.cloudstream

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

internal data class Cs3HistoryState(
    val status: String = "Not connected",
    val connected: Boolean = false,
    val scopeKey: String? = null,
    val rows: List<Cs3HistoryRow> = emptyList(),
) {
    fun visibleRows(profileId: Int): List<Cs3HistoryRow> =
        if (scopeKey != null && scopeKey == Cs3HistorySync.activeScope(profileId)) rows else emptyList()
}

internal object Cs3HistorySync {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(Cs3HistoryState())
    val state = _state.asStateFlow()
    private var client: SupabaseClient? = null
    private var job: Job? = null
    private val projectPattern = Regex("https://[a-z0-9]{20}\\.supabase\\.co")
    private val keyPattern = Regex("sb_publishable_[A-Za-z0-9_-]{20,200}")

    internal fun activeScope(profileId: Int): String? {
        val user = AuthRepository.state.value as? AuthState.Authenticated ?: return null
        if (user.isAnonymous || user.userId.isBlank() || ProfileRepository.activeProfileId != profileId) return null
        return Cs3HistoryIdentity.scope(user.userId, profileId)
    }

    // Never reuse the official Auth plugin session store; this is a distinct account/project.
    suspend fun connect(url: String, key: String, email: String, password: String, profileId: Int, upload: Boolean) = mutex.withLock {
        stopLocked()
        val endpoint = url.trim().trimEnd('/')
        val publicKey = key.trim()
        val scopeKey = activeScope(profileId)
        if (scopeKey == null || !projectPattern.matches(endpoint) || !keyPattern.matches(publicKey) ||
            endpoint.equals(ServerConfigurationRepository.active.value.backendUrl.trimEnd('/'), ignoreCase = true) ||
            email.isBlank() || password.isBlank()) {
            _state.value = Cs3HistoryState("Use a separate Supabase project URL, publishable key and account; select a signed-in Nuvio profile.")
            return@withLock
        }
        _state.value = Cs3HistoryState("Connecting…")
        var fresh: SupabaseClient? = null
        try {
            val created = createSupabaseClient(endpoint, publicKey) {
                install(Auth) {
                    autoLoadFromStorage = false
                    autoSaveToStorage = false
                }
                install(Postgrest)
            }
            fresh = created
            val rows = withTimeout(25_000L) {
                created.auth.signInWith(Email) {
                    this.email = email.trim()
                    this.password = password
                }
                pull(created, scopeKey)
            }
            check(activeScope(profileId) == scopeKey)
            client = created
            fresh = null
            _state.value = Cs3HistoryState("Connected", true, scopeKey, rows)
            job = worker.launch {
                val sent = mutableMapOf<String, Long>()
                try {
                    while (isActive && activeScope(profileId) == scopeKey) {
                        try {
                            withTimeout(25_000L) {
                                if (upload) {
                                    val changed = WatchProgressRepository.cs3HistoryExport(profileId)
                                        .filter { (sent[it.episode_key] ?: -1L) < it.last_watched }
                                    for (batch in changed.chunked(30)) {
                                        check(activeScope(profileId) == scopeKey)
                                        created.postgrest.rpc("cs3_history_push_v1", buildJsonObject {
                                            put("p_scope", scopeKey)
                                            put("p_rows", json.encodeToJsonElement(batch))
                                        })
                                        batch.forEach { sent[it.episode_key] = it.last_watched }
                                    }
                                    if (sent.size > 400) sent.clear()
                                }
                                val latest = pull(created, scopeKey)
                                if (activeScope(profileId) == scopeKey)
                                    _state.value = Cs3HistoryState("Synced · ${latest.size} history entries", true, scopeKey, latest)
                            }
                        } catch (timeout: TimeoutCancellationException) {
                            if (activeScope(profileId) == scopeKey) _state.value = _state.value.copy(status = "Sync timed out; retrying.")
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) {
                            if (activeScope(profileId) == scopeKey) _state.value = _state.value.copy(status = "Sync unavailable; retrying. Verify your own project schema.")
                        }
                        delay(60_000L)
                    }
                } finally {
                    _state.value = Cs3HistoryState("Disconnected; reconnect after account/profile changes.")
                    withContext(NonCancellable) { runCatching { created.close() } }
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            _state.value = Cs3HistoryState("Connection timed out.")
        } catch (cancelled: CancellationException) {
            _state.value = Cs3HistoryState()
            throw cancelled
        } catch (_: Exception) {
            _state.value = Cs3HistoryState("Connection failed. Check your separate project, account and installed SQL migration.")
        } finally {
            withContext(NonCancellable) { fresh?.let { runCatching { it.close() } } }
        }
    }

    suspend fun disconnect() = mutex.withLock { stopLocked() }

    private suspend fun stopLocked() {
        val oldJob = job
        job = null
        if (oldJob != null) oldJob.cancelAndJoin() else client?.let { runCatching { it.close() } }
        client = null
        _state.value = Cs3HistoryState()
    }

    private suspend fun pull(client: SupabaseClient, scopeKey: String): List<Cs3HistoryRow> =
        client.postgrest.rpc("cs3_history_pull_v1", buildJsonObject { put("p_scope", scopeKey) })
            .decodeList<Cs3HistoryRow>().filter { it.valid() }.take(200)
}
