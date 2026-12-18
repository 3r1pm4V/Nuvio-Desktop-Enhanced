package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamProxyHeaders
import com.nuvio.app.features.streams.StreamSubtitle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal fun cs3PortedTitleId(detail: CloudStreamLoadItem): String = "cs3port:${detail.providerId}:${detail.data}"
internal fun cs3PortedVideoId(detail: CloudStreamLoadItem, episode: CloudStreamEpisode?): String =
    if (episode == null) cs3PortedTitleId(detail)
    else "${cs3PortedTitleId(detail)}:${episode.season ?: 1}:${episode.episode ?: episode.name}"

/** Process-only session. Sources are resolved on demand, not persisted or uploaded. */
internal class Cs3PortedSession(
    val detail: CloudStreamLoadItem,
    private val resolve: suspend (CloudStreamEpisode?) -> List<CloudStreamPlaybackSource>,
) {
    val parentId = cs3PortedTitleId(detail)
    private val episodes = detail.episodes.groupBy { cs3PortedVideoId(detail, it) }
        .mapNotNull { (id, entries) -> entries.singleOrNull()?.let { id to it } }.toMap()
    val meta = MetaDetails(
        id = parentId, type = detail.type.nuvioType, name = detail.name,
        poster = detail.posterUrl, description = detail.description,
        videos = episodes.map { (id, episode) ->
            MetaVideo(id = id, title = episode.name, season = episode.season, episode = episode.episode)
        },
    )
    fun contains(videoId: String): Boolean = videoId in episodes ||
        (detail.type.nuvioType == "movie" && detail.episodes.isEmpty() && videoId == parentId)

    suspend fun streams(videoId: String): List<StreamItem> {
        if (!contains(videoId)) return emptyList()
        return resolve(episodes[videoId]).map { source ->
            StreamItem(name = source.name, url = source.url, addonName = detail.providerId,
                addonId = detail.providerId, streamType = if (source.isHls) "hls" else null,
                behaviorHints = StreamBehaviorHints(
                    proxyHeaders = StreamProxyHeaders(request = source.headers)),
                externalSubtitles = source.subtitles.map {
                    StreamSubtitle(it.url, it.language, it.name, it.headers)
                })
        }
    }
}

internal object Cs3PortedSessions {
    private data class Bound(val profileId: Int, val scope: String?, val session: Cs3PortedSession)
    private val sessions = MutableStateFlow<List<Bound>>(emptyList())
    private fun Bound.active(): Boolean = profileId == ProfileRepository.activeProfileId &&
        scope == Cs3HistorySync.activeScope(profileId)
    fun register(profileId: Int, session: Cs3PortedSession) {
        val binding = Bound(profileId, Cs3HistorySync.activeScope(profileId), session)
        sessions.update { old -> (listOf(binding) + old.filter { it.active() && it.session.parentId != session.parentId }).take(8) }
    }
    fun meta(id: String): MetaDetails? = sessions.value.firstOrNull { it.active() && it.session.parentId == id }?.session?.meta
    fun resolveSession(videoId: String, parentId: String?): Cs3PortedSession? =
        sessions.value.filter { it.active() && (parentId == null || it.session.parentId == parentId) && it.session.contains(videoId) }
            .singleOrNull()?.session
}
