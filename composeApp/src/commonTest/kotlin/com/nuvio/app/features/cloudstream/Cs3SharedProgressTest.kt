package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.needsRemoteMetadataEnrichment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class Cs3SharedProgressTest {
    @Test
    fun canonicalFixtureIdentityAndResume() {
        val id = "cs3open:blender:big-buck-bunny:2008"
        assertEquals(id, Cs3OpenMedia.contentId)
        val row = WatchProgressEntry(
            contentType = "movie", parentMetaId = id, parentMetaType = "movie",
            videoId = id, title = Cs3OpenMedia.title, lastPositionMs = 42_000L,
            durationMs = 600_000L, lastUpdatedEpochMs = 1L,
        )
        assertEquals(42_000L, Cs3OpenMedia.launch(2, Cs3OpenMedia.source, row, false)?.initialPositionMs)
        assertEquals(0L, Cs3OpenMedia.launch(2, Cs3OpenMedia.source, row, true)?.initialPositionMs)
        assertEquals(0L, Cs3OpenMedia.launch(2, Cs3OpenMedia.source, row.copy(videoId = "other"), false)?.initialPositionMs)
        assertEquals(0L, Cs3OpenMedia.launch(2, Cs3OpenMedia.source, row.copy(isCompleted = true), false)?.initialPositionMs)
        assertNull(Cs3OpenMedia.launch(2, Cs3OpenMedia.source.copy(url = "https://invalid.example/test"), row, false))
        assertFalse(row.needsRemoteMetadataEnrichment())
    }
}
