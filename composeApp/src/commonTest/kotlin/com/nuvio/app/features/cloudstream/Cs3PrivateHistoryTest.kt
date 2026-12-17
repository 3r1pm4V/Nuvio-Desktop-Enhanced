package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.toContinueWatchingItem
import kotlin.test.*

class Cs3PrivateHistoryTest {
    private val parent = "cs3local:" + "a".repeat(64)
    private val video = "cs3local:" + "b".repeat(64)
    private fun entry() = WatchProgressEntry(
        contentType = "series", parentMetaId = parent, parentMetaType = "series",
        videoId = video, title = "Sample series", poster = "https://images.example.org/a.jpg",
        background = "https://images.example.org/b.jpg?token=private",
        seasonNumber = 1, episodeNumber = 3, episodeTitle = "Third",
        lastPositionMs = 1000, durationMs = 10000, lastUpdatedEpochMs = 1234,
        lastSourceUrl = "https://example.org/private-stream", providerName = "Sample",
    )
    @Test fun snapshotDoesNotExposeRouteOrStream() {
        val row = assertNotNull(Cs3HistoryRow.from(entry()))
        assertEquals("Sample series", row.title)
        assertNotEquals(parent, row.title_key)
        assertNotEquals(video, row.episode_key)
        assertNull(row.background)
        assertNotNull(row.poster)
        assertFalse(row.toString().contains("private-stream"))
        assertNull(Cs3HistoryRow.from(entry().copy(parentMetaId = "tt1234567")))
    }
    @Test fun desktopReplacesLegacyBlankCardWithoutMutatingProgress() {
        val row = assertNotNull(Cs3HistoryRow.from(entry()))
        val legacy = entry().copy(title = parent, poster = null).toContinueWatchingItem()
        val projected = mergeCs3HistoryItems(listOf(legacy), listOf(row), false).single()
        assertEquals("Sample series", projected.title)
        assertEquals(3, projected.episodeNumber)
        assertEquals(1000L, projected.resumePositionMs)
        assertTrue(Cs3HistoryIdentity.isDisplay(projected.parentMetaId))
        assertEquals(parent, legacy.parentMetaId)
    }
    @Test fun androidKeepsExactLocalRoute() {
        val local = entry().toContinueWatchingItem()
        val row = assertNotNull(Cs3HistoryRow.from(entry()))
        assertEquals(listOf(local), mergeCs3HistoryItems(listOf(local), listOf(row), true))
    }
    @Test fun duplicateAndCompletedHistoryDoNotCreateOldResumeCards() {
        val row = assertNotNull(Cs3HistoryRow.from(entry()))
        val finished = row.copy(last_watched = 1235, completed = true)
        assertTrue(mergeCs3HistoryItems(emptyList(), listOf(row, finished), false).isEmpty())
        assertEquals(1, mergeCs3HistoryItems(emptyList(), listOf(row, row), false).size)
    }
    @Test fun scopeSeparatesAccountsAndProfiles() {
        assertNotEquals(Cs3HistoryIdentity.scope("a", 1), Cs3HistoryIdentity.scope("a", 2))
        assertNotEquals(Cs3HistoryIdentity.scope("a", 1), Cs3HistoryIdentity.scope("b", 1))
    }
}
