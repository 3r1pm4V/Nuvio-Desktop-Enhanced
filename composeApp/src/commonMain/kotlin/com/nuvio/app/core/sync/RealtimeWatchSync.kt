package com.nuvio.app.core.sync

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingSettingsRepository
import com.nuvio.app.features.tracking.WatchProgressSource
import com.nuvio.app.features.tracking.effectiveWatchProgressSource
import com.nuvio.app.features.watchprogress.WatchProgressSourceCoordinator
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.random.Random

internal enum class RealtimeWatchStatus(val label: String) {
    Inactive("Inactive — periodic sync available"),
    Connecting("Connecting"),
    Subscribed("Subscribed — waiting for changes"),
    Retrying("Connection unavailable — retrying; periodic sync available"),
}

/** Invalidation only: never consume remote payload as a progress row or execute arbitrary actions. */
internal fun isWatchSyncInvalidation(
    record: JsonObject,
    userId: String,
    profileId: Int,
    ownClientId: String,
): Boolean {
    fun field(name: String): JsonPrimitive? = record[name] as? JsonPrimitive
    return userId.isNotBlank() &&
        field("user_id")?.contentOrNull == userId &&
        field("profile_id")?.intOrNull == profileId &&
        field("origin_client_id")?.contentOrNull != ownClientId &&
        field("surface")?.contentOrNull in setOf("watch_progress", "watched_items")
}

/**
 * Foreground-only Supabase invalidation listener; traditional RPC/delta pulls remain authoritative.
 * Protocol (sync_invalidations table/surface) is based on the GPL-3.0 Nuvio Desktop implementation.
 * Session scope belongs to SyncManager's account/profile foreground job.
 */
internal object RealtimeWatchSync {
    private val log = Logger.withTag("RealtimeWatchSync")
    private val lock = SynchronizedObject()
    private var activeToken: Any? = null
    private val mutableStatus = MutableStateFlow(RealtimeWatchStatus.Inactive)
    val status = mutableStatus.asStateFlow()

    private fun update(token: Any, value: RealtimeWatchStatus) = synchronized(lock) {
        if (activeToken === token) mutableStatus.value = value
    }

    private fun current(userId: String, profileId: Int): Boolean {
        val user = AuthRepository.state.value as? AuthState.Authenticated ?: return false
        val profile = ProfileRepository.state.value.activeProfile ?: return false
        return !user.isAnonymous && user.userId == userId &&
            profile.profileIndex == profileId &&
            (profile.userId.isBlank() || profile.userId == userId)
    }

    suspend fun run(userId: String, profileId: Int) = coroutineScope {
        val token = Any()
        synchronized(lock) {
            activeToken = token
            mutableStatus.value = RealtimeWatchStatus.Inactive
        }
        try {
            val config = ServerConfigurationRepository.active.value
            if (config.backendUrl.isBlank() || config.publishableKey.isBlank()) return@coroutineScope
            var retryMs = 1_000L
            while (isActive && current(userId, profileId)) {
                if (ServerConfigurationRepository.active.value != config) break
                update(token, RealtimeWatchStatus.Connecting)
                try {
                    listen(token, userId, profileId)
                } catch (_: TimeoutCancellationException) {
                    log.w { "Realtime subscription timed out; periodic sync remains available" }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    log.w { "Realtime watch subscription unavailable; periodic sync remains available" }
                }
                update(token, RealtimeWatchStatus.Retrying)
                delay(retryMs)
                retryMs = (retryMs * 2).coerceAtMost(60_000L)
            }
        } finally {
            synchronized(lock) {
                if (activeToken === token) {
                    activeToken = null
                    mutableStatus.value = RealtimeWatchStatus.Inactive
                }
            }
        }
    }

    private suspend fun listen(token: Any, userId: String, profileId: Int): Unit = coroutineScope {
        val client = SupabaseProvider.client
        val channel = client.channel("sync-invalidations-watch:${Random.nextLong()}")
        val pending = Channel<Unit>(Channel.CONFLATED)
        val ownClientId = SyncClientIdentity.currentClientId()
        try {
            // Register before subscribing, so an event arriving during handshake is not lost.
            launch(start = CoroutineStart.UNDISPATCHED) {
                channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
                    table = "sync_invalidations"
                    filter("user_id", FilterOperator.EQ, userId)
                }.collect { change ->
                    if (current(userId, profileId) &&
                        isWatchSyncInvalidation(change.record, userId, profileId, ownClientId)
                    ) pending.trySend(Unit)
                }
            }
            withTimeout(15_000L) { channel.subscribe(blockUntilSubscribed = true) }
            // A reconnect also triggers catch-up via the existing delta/snapshot logic.
            launch {
                channel.status.collectLatest { state ->
                    if (state == RealtimeChannel.Status.SUBSCRIBED) {
                        update(token, RealtimeWatchStatus.Subscribed)
                        pending.trySend(Unit)
                    } else {
                        update(token, RealtimeWatchStatus.Retrying)
                        delay(20_000L)
                        error("Realtime channel did not reconnect")
                    }
                }
            }
            launch {
                for (signal in pending) {
                    delay(750L)
                    pending.tryReceive() // Coalesce the burst into one serialized refresh.
                    if (!current(userId, profileId)) continue
                    TrackingProviderRegistry.ensureLoaded()
                    TrackingSettingsRepository.ensureLoaded()
                    val source = effectiveWatchProgressSource(
                        requestedSource = TrackingSettingsRepository.uiState.value.watchProgressSource,
                        isProviderAuthenticated = TrackingProviderRegistry::isAuthenticated,
                    )
                    if (source != WatchProgressSource.NUVIO_SYNC) continue
                    try {
                        // Coordinator serializes with other pulls and enforces account/profile generations.
                        val result = WatchProgressSourceCoordinator.refreshActiveSource(profileId, force = false)
                        if (!result.succeeded) log.w { "Realtime catch-up incomplete; normal sync remains available" }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        log.w { "Realtime catch-up failed; normal sync remains available" }
                    }
                    delay(3_000L) // Bound RPC frequency even during frequent playback writes.
                }
            }
            awaitCancellation()
        } finally {
            pending.close()
            withContext(NonCancellable) {
                withTimeoutOrNull(3_000L) {
                    try {
                        client.realtime.removeChannel(channel)
                    } catch (_: Exception) {
                        // Cleanup is best-effort, never blocks foreground/background transitions.
                    }
                }
            }
        }
    }
}
