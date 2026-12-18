package com.nuvio.app.features.cloudstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class Cs3PortedPlaybackRequestTest {
    @Test
    fun seriesSessionKeepsStableTitleAndResolvesExactEpisode() = runTest {
        val e1 = CloudStreamEpisode("opaque-a", "Episode 1", 1, 1)
        val e2 = CloudStreamEpisode("opaque-b", "Episode 2", 1, 2)
        val detail = CloudStreamLoadItem("fixture", "series", "Test", CloudStreamTvType.TvSeries,
            episodes = listOf(e1, e2))
        var requested: CloudStreamEpisode? = null
        val session = Cs3PortedSession(detail) { episode ->
            requested = episode
            listOf(CloudStreamPlaybackSource("Fixture", "https://example.invalid/video", isHls = true))
        }
        assertEquals(listOf(1, 2), session.meta.videos.map { it.episode })
        assertTrue(session.streams("cs3port:fixture:wrong:1:2").isEmpty())
        val nextStream = session.streams(cs3PortedVideoId(detail, e2)).single()
        assertEquals("https://example.invalid/video", nextStream.url)
        assertEquals("hls", nextStream.streamType)
        assertEquals(e2, requested)
        val launch = Cs3PortedPlaybackRequest("fixture", "Test", "series",
            cs3PortedVideoId(detail, e1), seasonNumber = 1, episodeNumber = 1,
            source = CloudStreamPlaybackSource("Fixture", "https://example.invalid/video"), session = session).toPlayerLaunch(1)
        assertEquals(session.parentId, launch.parentMetaId)
        assertEquals(cs3PortedVideoId(detail, e1), launch.videoId)
    }

    @Test
    fun mapsEpisodeAndResumeToPlayerLaunch() {
        val request = Cs3PortedPlaybackRequest(
            providerId = "fixture",
            title = "Licensed test",
            contentType = "series",
            contentId = "cs3port:fixture:item:1:23",
            seasonNumber = 1,
            episodeNumber = 23,
            episodeTitle = "Episode 23",
            source = CloudStreamPlaybackSource(
                name = "Test source",
                url = "https://example.invalid/test.m3u8",
                headers = mapOf("X-Example" to "fixture"),
                isHls = true,
            ),
            initialPositionMs = 42000L,
        )
        val launch = request.toPlayerLaunch(2)
        assertEquals(2, launch.profileId)
        assertEquals(request.contentId, launch.videoId)
        assertEquals(request.contentId, launch.parentMetaId)
        assertEquals(request.source.url, launch.sourceUrl)
        assertEquals(request.source.headers, launch.sourceHeaders)
        assertEquals("hls", launch.streamType)
        assertEquals(null, request.copy(source = request.source.copy(isHls = false)).toPlayerLaunch(2).streamType)
        assertEquals(23, launch.episodeNumber)
        assertEquals(42000L, launch.initialPositionMs)
        assertEquals(0L, request.copy(initialPositionMs = -1).toPlayerLaunch(2).initialPositionMs)
    }
}
