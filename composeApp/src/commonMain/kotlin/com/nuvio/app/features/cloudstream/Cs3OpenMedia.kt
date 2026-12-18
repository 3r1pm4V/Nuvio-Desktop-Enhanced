package com.nuvio.app.features.cloudstream

import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.watchprogress.WatchProgressEntry

/**
 * Compiled-in, explicitly allowed diagnostic media. Identity is independent
 * of a URL or a display title, and can be reused by a future mobile adapter.
 * No remote CS3 code, dynamic URLs or third-party credentials are accepted.
 */
internal object Cs3OpenMedia {
    const val providerId = "builtin-open-media"
    const val contentId = "cs3open:blender:big-buck-bunny:2008"
    const val title = "Big Buck Bunny"
    const val mediaUrl = "https://media.w3.org/2010/05/bunny/movie.mp4"
    const val attribution = "© 2008 Blender Foundation — CC BY 3.0. W3C test media; original movie credits retained."
    const val licenseUrl = "https://peach.blender.org/about/"
    val source = CloudStreamPlaybackSource(name = "W3C test MP4", url = mediaUrl)

    fun matches(parentId: String?, videoId: String?): Boolean =
        parentId == contentId && videoId == contentId

    fun launch(
        profileId: Int,
        resolvedSource: CloudStreamPlaybackSource,
        progress: WatchProgressEntry?,
        startFromBeginning: Boolean,
    ): PlayerLaunch? {
        if (resolvedSource != source) return null
        val resume = progress?.takeIf {
            !startFromBeginning && it.isResumable && matches(it.parentMetaId, it.videoId)
        }
        return PlayerLaunch(
            profileId = profileId,
            title = title,
            sourceUrl = source.url,
            providerName = "CS3 Open Media",
            providerAddonId = providerId,
            streamTitle = source.name,
            contentType = "movie",
            videoId = contentId,
            parentMetaId = contentId,
            parentMetaType = "movie",
            pauseDescription = attribution,
            initialPositionMs = resume?.lastPositionMs?.coerceAtLeast(0L) ?: 0L,
            initialProgressFraction = resume?.takeIf { it.durationMs <= 0L }?.progressFraction?.takeIf { it > 0f },
        )
    }
}

internal val LocalCs3OpenMediaPlayback = staticCompositionLocalOf<
    ((CloudStreamPlaybackSource, Boolean) -> Unit)?
> { null }

internal data class Cs3PortedPlaybackRequest(
    val providerId: String,
    val title: String,
    val contentType: String,
    val contentId: String,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeTitle: String? = null,
    val posterUrl: String? = null,
    val source: CloudStreamPlaybackSource,
    val initialPositionMs: Long? = null,
    val session: Cs3PortedSession? = null,
    val historyUpdatedAtMs: Long? = null,
) {
    fun toPlayerLaunch(profileId: Int): PlayerLaunch = PlayerLaunch(
        profileId = profileId,
        title = title,
        sourceUrl = source.url,
        sourceHeaders = source.headers,
        streamType = if (source.isHls) "hls" else null,
        externalSubtitles = source.subtitles.map { com.nuvio.app.features.streams.StreamSubtitle(it.url, it.language, it.name, it.headers) },
        poster = posterUrl,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        episodeTitle = episodeTitle,
        streamTitle = source.name,
        providerName = providerId,
        providerAddonId = providerId,
        contentType = contentType,
        videoId = contentId,
        parentMetaId = session?.parentId ?: contentId,
        parentMetaType = contentType,
        initialPositionMs = initialPositionMs?.coerceAtLeast(0L) ?: 0L,
    )
}

internal val LocalCs3PortedPlayback = staticCompositionLocalOf<
    ((Cs3PortedPlaybackRequest) -> Unit)?
> { null }
