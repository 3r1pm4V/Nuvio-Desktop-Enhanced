package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.*

class Cs3PortedWritebackTest {
    private val row = Cs3HistoryRow("a".repeat(64), "b".repeat(64), "series", "Fixture",
        provider = "NguonC", season = 1, episode = 23, position_ms = 60000,
        duration_ms = 2_600_000, last_watched = 1000)
    private val binding = Cs3ConfirmedHistoryBinding(1, "scope",
        Cs3HistoryConfig("https://example.invalid", "public", "user@example.invalid"),
        row, "cs3port:kkphim:fixture", "cs3port:kkphim:fixture:1:23", "kkphim", 2000)
    private val progress = WatchProgressEntry(
        contentType = "series", parentMetaId = binding.parentId, parentMetaType = "series",
        videoId = binding.videoId, title = "Fixture", seasonNumber = 1, episodeNumber = 23,
        lastPositionMs = 120000, durationMs = 2_600_000, lastUpdatedEpochMs = 3000,
        providerName = "kkphim", lastSourceUrl = "https://example.invalid/private",
    )
    @Test fun confirmedAlternateWritesExistingKeysAndActualProvider() {
        val exported = assertNotNull(binding.project(progress))
        assertEquals(row.title_key, exported.title_key)
        assertEquals(row.episode_key, exported.episode_key)
        assertEquals("KKPhim", exported.provider)
        assertEquals(120000L, exported.position_ms)
        assertFalse(exported.toString().contains("private"))
    }
    @Test fun standaloneExportsStableSafeIdentityForNewEpisodes() {
        val first = assertNotNull(Cs3HistoryRow.fromPorted(progress))
        val next = assertNotNull(Cs3HistoryRow.fromPorted(progress.copy(
            videoId = binding.parentId + ":1:24", episodeNumber = 24)))
        assertEquals(first.title_key, next.title_key)
        assertNotEquals(first.episode_key, next.episode_key)
        assertEquals("KKPhim", next.provider)
        assertFalse(first.toString().contains("cs3port:"))
        assertFalse(first.toString().contains("private"))
        assertNull(Cs3HistoryRow.fromPorted(progress.copy(title = binding.parentId)))
        assertNull(Cs3HistoryRow.fromPorted(progress.copy(providerName = null)))
        assertNull(Cs3HistoryRow.fromPorted(progress.copy(episodeNumber = 24)))
    }
    @Test fun rejectsUnconfirmedEpisodeStaleProgressAndDifferentEdition() {
        assertNull(binding.project(progress.copy(episodeNumber = 24)))
        assertNull(binding.project(progress.copy(videoId = "other")))
        assertNull(binding.project(progress.copy(providerName = "nguonc")))
        assertNull(binding.project(progress.copy(lastUpdatedEpochMs = 2000)))
        assertNull(binding.project(progress.copy(durationMs = 1_000_000)))
    }
}
