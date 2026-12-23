package com.nuvio.app.features.cloudstream

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.isInvalidRefreshError
import com.nuvio.app.core.auth.isInvalidSessionError
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.user.UserSession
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
import kotlin.time.TimeSource

internal data class Cs3HistoryState(
    val status: String = "Not connected",
    val connected: Boolean = false,
    val scopeKey: String? = null,
    val rows: List<Cs3HistoryRow> = emptyList(),
) {
    fun visibleRows(profileId: Int): List<Cs3HistoryRow> {
        if (scopeKey == null || scopeKey != Cs3HistorySync.activeScope(profileId)) return emptyList()
        val dismissedTitles = Cs3HistorySync.dismissedTitleTimestampsSnapshot()
        if (dismissedTitles.isEmpty()) return rows
        return rows.filterNot { row ->
            val dismissedAt = dismissedTitles[row.title_key] ?: return@filterNot false
            row.last_watched <= dismissedAt
        }
    }
}

internal object Cs3HistorySync {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(Cs3HistoryState())
    val state = _state.asStateFlow()
    private var job: Job? = null
    private var jobScope: String? = null
    // If the OS vault cannot be cleared, block restoration in this process and report the failure.
    private val blocked = mutableSetOf<String>()
    private const val DISMISS_PREFIX = "cs3dismiss:"
    private val dismissedLock = Any()
    private val dismissedTitleTimestamps = mutableMapOf<String, Long>()

    internal fun dismissedTitleTimestampsSnapshot(): Map<String, Long> {
        val persisted = ContinueWatchingPreferencesRepository.uiState.value.dismissedNextUpKeys
        val combined = synchronized(dismissedLock) { HashMap(dismissedTitleTimestamps) }
        for (raw in persisted) {
            if (!raw.startsWith(DISMISS_PREFIX)) continue
            val rest = raw.removePrefix(DISMISS_PREFIX)
            val sep = rest.lastIndexOf(':')
            if (sep <= 0) continue
            val titleKey = rest.substring(0, sep)
            val ts = rest.substring(sep + 1).toLongOrNull() ?: continue
            val prev = combined[titleKey]
            if (prev == null || ts > prev) combined[titleKey] = ts
        }
        return combined
    }

    internal fun dismissHistoryItem(parentMetaId: String, videoId: String = parentMetaId) {
        val titleKey = when {
            Cs3HistoryIdentity.isDisplay(parentMetaId) -> parentMetaId.removePrefix("cs3history:")
            Cs3HistoryIdentity.isPorted(parentMetaId) -> Cs3HistoryIdentity.portedTitleKey(parentMetaId)
            Cs3HistoryIdentity.isLocal(parentMetaId) -> Cs3HistoryIdentity.titleKey(parentMetaId)
            else -> null
        } ?: return
        val current = _state.value
        val rowMax = current.rows.filter { it.title_key == titleKey }.maxOfOrNull { it.last_watched } ?: 0L
        val entryMax = WatchProgressRepository.resumeEntryForSeries(parentMetaId)?.lastUpdatedEpochMs
            ?: WatchProgressRepository.progressForVideo(videoId, parentMetaId)?.lastUpdatedEpochMs
            ?: 0L
        val dismissedAt = maxOf(rowMax, entryMax, 1L)
        synchronized(dismissedLock) {
            val prev = dismissedTitleTimestamps[titleKey]
            if (prev == null || dismissedAt > prev) {
                dismissedTitleTimestamps[titleKey] = dismissedAt
            }
        }
        ContinueWatchingPreferencesRepository.replaceDismissedNextUpKey("$DISMISS_PREFIX$titleKey:", "$DISMISS_PREFIX$titleKey:$dismissedAt")
        val filtered = current.rows.filterNot { it.title_key == titleKey && it.last_watched <= dismissedAt }
        if (filtered.size != current.rows.size) {
            _state.value = current.copy(rows = filtered)
        }
    }

    internal fun activeScope(profileId: Int): String? {
        val user = AuthRepository.state.value as? AuthState.Authenticated ?: return null
        if (user.isAnonymous || user.userId.isBlank() || ProfileRepository.activeProfileId != profileId) return null
        return Cs3HistoryIdentity.scope(user.userId, profileId)
    }

    suspend fun saveConfiguration(profileId: Int, config: Cs3HistoryConfig): Boolean = withContext(Dispatchers.Default) {
        mutex.withLock {
            val scope = activeScope(profileId) ?: return@withLock false
            saveLocked(scope, config)
        }
    }

    private suspend fun saveLocked(scope: String, config: Cs3HistoryConfig): Boolean {
        if (Cs3HistoryConfigs.load(scope) != config) {
            stopLocked()
            blocked.add(scope)
            if (!Cs3PrivateSessions.clear(scope)) return false
        }
        return Cs3HistoryConfigs.save(scope, config)
    }

    // A manual login saves only the refresh token, and only inside the device vault.
    suspend fun connect(url: String, key: String, email: String, password: String, profileId: Int, upload: Boolean) =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                val config = Cs3HistoryConfigs.validate(url, key, email)
                val scope = activeScope(profileId)
                if (config == null || scope == null || password.isBlank()) return@withLock
                stopLocked()
                if (!saveLocked(scope, config)) {
                    _state.value = Cs3HistoryState("Could not save private configuration on this device.", scopeKey = scope)
                    return@withLock
                }
                // Do not reuse a previous token after an explicit new login attempt.
                blocked.add(scope)
                if (!Cs3PrivateSessions.clear(scope)) {
                    _state.value = Cs3HistoryState("Could not clear the previous saved session.", scopeKey = scope)
                    return@withLock
                }
                startLocked(config, scope, profileId, upload, password, null)
            }
        }

    // Invoked once the app gate has unlocked the active profile, then periodically for retry.
    suspend fun activate(profileId: Int?, upload: Boolean) = withContext(Dispatchers.Default) {
        mutex.withLock {
            val scope = profileId?.let(::activeScope)
            if (scope == null) {
                stopLocked()
                return@withLock
            }
            if (jobScope != null && jobScope != scope) stopLocked()
            if (jobScope == scope && job?.isActive == true) return@withLock
            if (_state.value.scopeKey == scope && _state.value.status.startsWith("Private session expired or revoked")) {
                blocked.add(scope)
                return@withLock
            }
            if (scope in blocked) return@withLock
            val config = Cs3HistoryConfigs.load(scope)?.let { Cs3HistoryConfigs.validate(it.url, it.key, it.email) }
                ?: return@withLock
            val token = Cs3PrivateSessions.load(scope, config) ?: return@withLock
            startLocked(config, scope, requireNotNull(profileId), upload, null, token)
        }
    }

    suspend fun disconnect(profileId: Int, forgetConfig: Boolean = false): Boolean = withContext(Dispatchers.Default) {
        mutex.withLock {
            val scope = activeScope(profileId) ?: return@withLock false
            blocked.add(scope)
            stopLocked()
            val cleared = Cs3PrivateSessions.clear(scope)
            val configCleared = !forgetConfig || (cleared && Cs3HistoryConfigs.clear(scope))
            _state.value = Cs3HistoryState(
                if (cleared && configCleared) "Private sync disconnected." else "Could not clear private session/configuration. Automatic restoration blocked for this run.",
                scopeKey = scope,
            )
            cleared && configCleared
        }
    }

    private fun newClient(config: Cs3HistoryConfig): SupabaseClient =
        createSupabaseClient(config.url, config.key) {
            
            install(Auth) {
                // Never use the SDK's default store (shared with official Nuvio auth).
                autoLoadFromStorage = false
                autoSaveToStorage = false
                alwaysAutoRefresh = false
            }
            install(Postgrest)
        }

    private suspend fun startLocked(
        config: Cs3HistoryConfig, scope: String, profileId: Int, upload: Boolean,
        password: String?, savedToken: String?,
    ) {
        _state.value = Cs3HistoryState(if (password == null) "Restoring private session…" else "Connecting…", scopeKey = scope)
        var fresh: SupabaseClient? = null
        var authenticated = false
        try {
            val created = newClient(config)
            fresh = created
            val session = withTimeout(25_000L) {
                val result = if (password != null) {
                    created.auth.signInWith(Email) {
                        this.email = config.email
                        this.password = password
                    }
                    checkNotNull(created.auth.currentSessionOrNull())
                } else {
                    created.auth.refreshSession(refreshToken = requireNotNull(savedToken))
                }
                // Save rotated token immediately before other network requests.
                val stored = Cs3PrivateSessions.save(scope, config, result.refreshToken)
                if (stored) blocked.remove(scope) else {
                    blocked.add(scope)
                    Cs3PrivateSessions.clear(scope)
                }
                authenticated = true
                if (password == null) created.auth.importSession(result)
                result
            }
            if (activeScope(profileId) != scope) return
            _state.value = Cs3HistoryState(
                if (scope in blocked) "Connected for this run; secure session storage unavailable." else "Connected · session saved securely",
                true, scope,
            )
            jobScope = scope
            val initiallyStored = scope !in blocked
            job = worker.launch { syncLoop(created, config, scope, profileId, upload, session, initiallyStored) }
            fresh = null
        } catch (timeout: TimeoutCancellationException) {
            _state.value = Cs3HistoryState(
                if (authenticated) "Session saved; connection timed out. Retrying when possible."
                else if (password == null) "Private session restore timed out; retrying." else "Private sign-in timed out.",
                scopeKey = scope,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (password == null && !authenticated && (error.isInvalidRefreshError() || error.isInvalidSessionError())) {
                blocked.add(scope)
                val cleared = Cs3PrivateSessions.clear(scope)
                _state.value = Cs3HistoryState(if (cleared) "Private session expired or revoked. Sign in again." else "Private session revoked; vault could not be cleared.", scopeKey = scope)
            } else {
                _state.value = Cs3HistoryState(if (password == null) "Private session restore unavailable; retrying." else "Private sign-in failed. Check project URL, key, account, password and network.", scopeKey = scope)
            }
        } finally {
            withContext(NonCancellable) { fresh?.let { runCatching { it.close() } } }
        }
    }

    private suspend fun syncLoop(
        created: SupabaseClient, config: Cs3HistoryConfig, scope: String, profileId: Int,
        upload: Boolean, initial: UserSession, initiallyStored: Boolean,
    ) {
        var session = initial
        var sessionStored = initiallyStored
        var issued = TimeSource.Monotonic.markNow()
        val sent = mutableMapOf<String, Long>()
        try {
            while (currentCoroutineContext().isActive && activeScope(profileId) == scope) {
                // Refresh manually before expiration to persist rotations without touching official auth.
                val refreshAtMs = (session.expiresIn.coerceIn(10L, 86_400L) * 750L)
                if (issued.elapsedNow().inWholeMilliseconds >= refreshAtMs) {
                    try {
                        withTimeout(25_000L) {
                            val next = created.auth.refreshSession(refreshToken = session.refreshToken)
                            sessionStored = Cs3PrivateSessions.save(scope, config, next.refreshToken)
                            if (!sessionStored) Cs3PrivateSessions.clear(scope)
                            session = next
                            issued = TimeSource.Monotonic.markNow()
                            created.auth.importSession(next)
                        }
                    } catch (timeout: TimeoutCancellationException) {
                        _state.value = _state.value.copy(status = "Private session refresh timed out; retrying.")
                        delay(30_000L)
                        continue
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        if (error.isInvalidRefreshError() || error.isInvalidSessionError()) {
                            val cleared = Cs3PrivateSessions.clear(scope)
                            _state.value = Cs3HistoryState(if (cleared) "Private session expired or revoked. Sign in again." else "Private session expired or revoked; vault could not be cleared.", scopeKey = scope)
                            return
                        }
                        _state.value = _state.value.copy(status = "Private session refresh unavailable; retrying.")
                        delay(30_000L)
                        continue
                    }
                }
                try {
                    withTimeout(25_000L) {
                        // Existing confirmed identities and standalone desktop episodes share safe metadata.
                        var latest = pull(created, scope)
                        val exported = WatchProgressRepository.cs3HistoryExport(profileId)
                        if (exported.isNotEmpty()) {
                            val remote = latest.associateBy { it.episode_key }
                            val changed = exported.filter { row ->
                                val current = remote[row.episode_key]
                                (current == null || (current.title_key == row.title_key &&
                                    current.last_watched < row.last_watched)) &&
                                    (sent[row.episode_key] ?: -1L) < row.last_watched
                            }
                            for (batch in changed.chunked(30)) {
                                check(activeScope(profileId) == scope)
                                created.postgrest.rpc("cs3_history_push_v1", buildJsonObject {
                                    put("p_scope", scope)
                                    put("p_rows", json.encodeToJsonElement(batch))
                                })
                                batch.forEach { sent[it.episode_key] = it.last_watched }
                            }
                            if (sent.size > 400) sent.clear()
                            if (changed.isNotEmpty()) latest = pull(created, scope)
                        }
                        check(activeScope(profileId) == scope)
                        if (activeScope(profileId) == scope) {
                            val suffix = if (sessionStored) "" else " · session not saved"
                            _state.value = Cs3HistoryState("Synced · ${latest.size} history entries$suffix", true, scope, latest)
                        }
                    }
                } catch (timeout: TimeoutCancellationException) {
                    if (activeScope(profileId) == scope) _state.value = _state.value.copy(status = "History request timed out; retrying.")
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (activeScope(profileId) == scope) _state.value = _state.value.copy(status = "Signed in, but history sync unavailable; verify SQL migration and permissions.")
                }
                val untilRefresh = refreshAtMs - issued.elapsedNow().inWholeMilliseconds
                delay(untilRefresh.coerceIn(1_000L, 60_000L))
            }
        } finally {
            withContext(NonCancellable) { runCatching { created.close() } }
            if (_state.value.scopeKey == scope && _state.value.connected) _state.value = Cs3HistoryState(scopeKey = scope)
        }
    }

    private suspend fun stopLocked() {
        Cs3PortedWriteback.clear()
        synchronized(dismissedLock) { dismissedTitleTimestamps.clear() }
        val oldJob = job
        job = null
        jobScope = null
        oldJob?.cancelAndJoin()
        _state.value = Cs3HistoryState()
    }

    private suspend fun pull(client: SupabaseClient, scopeKey: String): List<Cs3HistoryRow> =
        client.postgrest.rpc("cs3_history_pull_v1", buildJsonObject { put("p_scope", scopeKey) })
            .decodeList<Cs3HistoryRow>().filter { it.valid() }.take(200)
}
