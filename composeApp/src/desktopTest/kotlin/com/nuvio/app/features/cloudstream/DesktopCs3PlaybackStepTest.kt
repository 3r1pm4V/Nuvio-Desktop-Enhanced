package com.nuvio.app.features.cloudstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DesktopCs3PlaybackStepTest {
    private val episode = CloudStreamEpisode(data = "opaque-23", name = "Episode 23", episode = 23)
    private val source = CloudStreamPlaybackSource(name = "Fixture", url = "https://example.invalid/test.mp4")

    @Test fun readyPreservesSelectedEpisodeAndSource() {
        val state = assertIs<DesktopCs3PlaybackStep.Ready>(
            resolvedPlaybackStep(episode, DesktopCs3Result.Success(listOf(source))),
        )
        assertEquals(episode, state.episode)
        assertEquals(listOf(source), state.sources)
    }

    @Test fun failureKeepsSelectedEpisodeForRetry() {
        val state = assertIs<DesktopCs3PlaybackStep.Failed>(
            resolvedPlaybackStep(episode, DesktopCs3Result.Failure("No source")),
        )
        assertEquals(episode, state.episode)
        assertEquals("No source", state.message)
    }

    @Test fun emptyResultDoesNotPresentPlayButton() {
        assertIs<DesktopCs3PlaybackStep.Failed>(
            resolvedPlaybackStep(null, DesktopCs3Result.Success(emptyList())),
        )
    }
}
