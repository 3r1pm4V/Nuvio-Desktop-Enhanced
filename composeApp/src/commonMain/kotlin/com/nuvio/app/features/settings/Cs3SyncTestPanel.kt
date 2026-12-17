package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.sync.RealtimeWatchSync
import com.nuvio.app.features.cloudstream.Cs3OpenMedia
import com.nuvio.app.features.cloudstream.LocalCs3OpenMediaPlayback
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tracking.WatchProgressSource
import com.nuvio.app.features.watching.sync.SupabaseProgressSyncAdapter
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A read-only diagnostic of the existing progress RPC. Never uploads plugin URLs or opaque data. */
@Composable
internal fun Cs3SyncTestPanel(showPlaybackControls: Boolean = true) {
    val auth by AuthRepository.state.collectAsState()
    val profiles by ProfileRepository.state.collectAsState()
    val config by ServerConfigurationRepository.active.collectAsState()
    val progress by WatchProgressRepository.uiState.collectAsState()
    val realtimeStatus by RealtimeWatchSync.status.collectAsState()
    val user = auth as? AuthState.Authenticated
    val profile = profiles.activeProfile
    val validProfile = user != null && !user.isAnonymous && profile != null &&
        user.userId.isNotBlank() && (profile.userId.isBlank() || profile.userId == user.userId)
    val configured = config.backendUrl.isNotBlank() && config.publishableKey.isNotBlank()
    val sourceMatches = progress.source == WatchProgressSource.NUVIO_SYNC
    val play = LocalCs3OpenMediaPlayback.current
    val saved = progress.entries.firstOrNull { Cs3OpenMedia.matches(it.parentMetaId, it.videoId) }
    key(user?.userId, profile?.profileIndex, config.backendUrl, sourceMatches) {
        var result by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Cross-device progress test", style = MaterialTheme.typography.titleMedium)
            Text("Realtime: " + realtimeStatus.label)
            Text(Cs3OpenMedia.title + " — " + Cs3OpenMedia.attribution)
            Text("Use the same authorized backend, signed-in account and profile on Android and Windows. Select Nuvio Sync as watch progress source.")
            Text("Profile: " + (profile?.profileIndex?.toString() ?: "not selected") +
                " · Local position: " + (saved?.lastPositionMs?.div(1000L)?.let { "$it s" } ?: "not saved"))
            if (showPlaybackControls) {
            Button(enabled = play != null && profile != null, onClick = { play?.invoke(Cs3OpenMedia.source, false) }) {
                Text(if (saved?.isResumable == true) "Resume test video" else "Play test video")
            }
            TextButton(enabled = play != null && profile != null, onClick = { play?.invoke(Cs3OpenMedia.source, true) }) {
                Text("Play from beginning")
            }
            }
            Button(enabled = validProfile && configured && sourceMatches && !busy, onClick = {
                val profileId = profile?.profileIndex ?: return@Button
                busy = true
                result = null
                scope.launch {
                    try {
                        result = withTimeoutOrNull(15_000L) {
                            val rows = SupabaseProgressSyncAdapter.pull(profileId = profileId)
                            val row = rows.filter { Cs3OpenMedia.matches(it.contentId, it.videoId) }
                                .maxByOrNull { it.lastWatched }
                            if (row == null) "Cloud reachable; no test video progress saved yet."
                            else "Cloud position: ${row.position / 1000L} s (duration ${row.duration / 1000L} s)."
                        } ?: "Cloud check timed out. Try again."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        result = "Cloud check failed. Verify connection, backend and account."
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "Checking…" else "Check cloud progress") }
            if (!configured) Text("Backend is not configured.")
            else if (!validProfile) Text("Sign in with a non-guest account and select a profile.")
            else if (!sourceMatches) Text("Select Nuvio Sync in tracking settings to test cross-device progress.")
            result?.let { Text(it) }
            Text("This built-in video is a sync test, not a port of Android CS3 plugins.", style = MaterialTheme.typography.bodySmall)
            Cs3PrivateHistoryPanel(profile?.profileIndex, validProfile, upload = false)
        }
    }
}
