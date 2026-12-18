package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

/** Only the explicitly confirmed existing Android episode is eligible for writeback.
 * A desktop-only episode has no verified Android hash and is not uploaded. */
internal data class Cs3ConfirmedHistoryBinding(
    val profileId: Int, val scope: String, val config: Cs3HistoryConfig,
    val original: Cs3HistoryRow, val parentId: String, val videoId: String,
    val providerId: String, val openedAt: Long,
) {
    fun project(entry: WatchProgressEntry): Cs3HistoryRow? {
        if (entry.parentMetaId != parentId || entry.videoId != videoId ||
            entry.providerName != providerId || entry.contentType != original.content_type ||
            entry.seasonNumber != original.season || entry.episodeNumber != original.episode ||
            entry.title.trim().lowercase() != original.title.trim().lowercase() ||
            entry.lastUpdatedEpochMs <= maxOf(openedAt, original.last_watched) ||
            entry.durationMs <= 0 || abs(entry.durationMs - original.duration_ms) >
                (original.duration_ms / 20).coerceIn(15_000L, 90_000L)) return null
        val provider = when (providerId) {
            "kkphim" -> "KKPhim"
            "nguonc" -> "NguonC"
            else -> return null
        }
        return original.copy(provider = provider,
            position_ms = entry.lastPositionMs.coerceIn(0, entry.durationMs),
            duration_ms = entry.durationMs, last_watched = entry.lastUpdatedEpochMs,
            completed = entry.isEffectivelyCompleted).takeIf { it.valid() }
    }
}

internal object Cs3PortedWriteback {
    private val bindings = MutableStateFlow<List<Cs3ConfirmedHistoryBinding>>(emptyList())
    fun confirm(profileId: Int, scope: String, row: Cs3HistoryRow, request: Cs3PortedPlaybackRequest) {
        if (Cs3HistorySync.activeScope(profileId) != scope || !Cs3HistorySync.state.value.connected ||
            !row.valid() || row.completed || request.contentType != row.content_type ||
            request.seasonNumber != row.season || request.episodeNumber != row.episode ||
            request.title.trim().lowercase() != row.title.trim().lowercase()) return
        val config = Cs3HistoryConfigs.load(scope) ?: return
        val session = request.session ?: return
        if (!session.contains(request.contentId) || session.detail.providerId != request.providerId) return
        val binding = Cs3ConfirmedHistoryBinding(profileId, scope, config, row, session.parentId,
            request.contentId, request.providerId, WatchProgressClock.nowEpochMs())
        bindings.update { old -> (listOf(binding) + old.filter {
            it.scope == scope && it.config == config && it.videoId != binding.videoId &&
                it.original.episode_key != row.episode_key
        }).take(32) }
    }
    fun export(profileId: Int, entries: List<WatchProgressEntry>): List<Cs3HistoryRow> {
        val scope = Cs3HistorySync.activeScope(profileId) ?: return emptyList()
        val config = Cs3HistoryConfigs.load(scope) ?: return emptyList()
        return bindings.value.filter { it.profileId == profileId && it.scope == scope && it.config == config }
            .mapNotNull { binding -> entries.mapNotNull(binding::project).maxByOrNull { it.last_watched } }
    }
    fun clear() { bindings.value = emptyList() }
}
