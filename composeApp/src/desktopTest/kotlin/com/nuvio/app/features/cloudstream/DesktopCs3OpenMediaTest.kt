package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

class DesktopCs3OpenMediaTest {
    @Test
    fun searchAndResolveOnlyAllowedMedia() = runTest {
        val runtime = DesktopCs3Runtime(
            listOf(DesktopCs3FixtureProvider, DesktopCs3OpenMediaProvider),
            StandardTestDispatcher(testScheduler),
        )
        val found = runtime.searchAll("Bunny")
        val result = assertIs<DesktopCs3Result.Success<List<CloudStreamSearchItem>>>(
            found[Cs3OpenMedia.providerId],
        ).value.single()
        assertEquals(Cs3OpenMedia.contentId, result.data)
        val loaded = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(runtime.load(result)).value
        val source = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(runtime.resolve(loaded)).value.single()
        assertEquals(Cs3OpenMedia.source, source)
        assertNull(Cs3OpenMedia.launch(1, source.copy(url = "https://other.invalid/video"), null, false))
        assertTrue(assertIs<DesktopCs3Result.Success<List<CloudStreamSearchItem>>>(
            found[DesktopCs3FixtureProvider.id],
        ).value.isEmpty())
        assertIs<DesktopCs3Result.Failure>(runtime.load(result.copy(data = "unknown")))
    }

    @Test
    fun exactIdentityResumesAndRestartOrWrongIdDoesNot() {
        val entry = WatchProgressEntry(
            contentType = "movie", parentMetaId = Cs3OpenMedia.contentId,
            parentMetaType = "movie", videoId = Cs3OpenMedia.contentId, title = Cs3OpenMedia.title,
            lastPositionMs = 42_000, durationMs = 600_000, lastUpdatedEpochMs = 1,
        )
        val resumed = requireNotNull(Cs3OpenMedia.launch(3, Cs3OpenMedia.source, entry, false))
        assertEquals(3, resumed.profileId)
        assertEquals(42_000L, resumed.initialPositionMs)
        assertEquals(entry.videoId, resumed.videoId)
        assertEquals(0L, Cs3OpenMedia.launch(3, Cs3OpenMedia.source, entry, true)?.initialPositionMs)
        assertEquals(0L, Cs3OpenMedia.launch(3, Cs3OpenMedia.source, entry.copy(videoId = "wrong"), false)?.initialPositionMs)
        assertEquals(0L, Cs3OpenMedia.launch(3, Cs3OpenMedia.source, entry.copy(isCompleted = true), false)?.initialPositionMs)
    }
}
