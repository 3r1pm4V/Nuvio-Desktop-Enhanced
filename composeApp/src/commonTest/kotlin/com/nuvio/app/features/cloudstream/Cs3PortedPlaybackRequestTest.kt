package com.nuvio.app.features.cloudstream

import kotlin.test.Test
import kotlin.test.assertEquals

class Cs3PortedPlaybackRequestTest {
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
            ),
            initialPositionMs = 42000L,
        )
        val launch = request.toPlayerLaunch(2)
        assertEquals(2, launch.profileId)
        assertEquals(request.contentId, launch.videoId)
        assertEquals(request.contentId, launch.parentMetaId)
        assertEquals(request.source.url, launch.sourceUrl)
        assertEquals(request.source.headers, launch.sourceHeaders)
        assertEquals(23, launch.episodeNumber)
        assertEquals(42000L, launch.initialPositionMs)
        assertEquals(0L, request.copy(initialPositionMs = -1).toPlayerLaunch(2).initialPositionMs)
    }
}
