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
    @Test fun duplicateLegacyCardsKeepNewestWithoutChangingHistory() {
        val first = assertNotNull(Cs3HistoryRow.from(entry()))
        val second = first.copy(title_key = "c".repeat(64), episode_key = "d".repeat(64),
            last_watched = 2000, position_ms = 5000)
        val projected = mergeCs3HistoryItems(listOf(entry().toContinueWatchingItem()), listOf(first, second), false)
        assertEquals(1, projected.size)
        assertEquals(5000L, projected.single().resumePositionMs)
        assertEquals(1000L, first.position_ms)
        assertEquals(2, mergeCs3HistoryItems(emptyList(), listOf(first, second.copy(provider = "Other")), false).size)
        assertEquals(2, mergeCs3HistoryItems(emptyList(), listOf(first, second.copy(poster = null)), false).size)
        assertEquals(2, mergeCs3HistoryItems(emptyList(), listOf(first, second.copy(episode = 4)), false).size)
        assertTrue(mergeCs3HistoryItems(emptyList(), listOf(first, second.copy(completed = true)), false).isEmpty())
    }
    @Test fun desktopGroupsAcrossProvidersWithoutDroppingOriginalRoutes() {
        val remote = assertNotNull(Cs3HistoryRow.from(entry())).copy(provider = "NguonC")
        val native = entry().copy(
            parentMetaId = "cs3port:kkphim:sample", videoId = "cs3port:kkphim:sample:1:3",
            providerName = "kkphim", lastUpdatedEpochMs = 3000, lastPositionMs = 4000,
        )
        val localCard = native.toContinueWatchingItem()
        val remoteCard = remote.displayItem()
        val differentEpisode = remote.copy(episode = 4, episode_key = "f".repeat(64)).displayItem()
        val other = localCard.copy(parentMetaId = "tt9999999", videoId = "tt9999999:1:3")
        val grouped = groupCs3ContinueWatching(listOf(remoteCard, localCard, differentEpisode, other), listOf(native), listOf(remote))
        assertEquals(3, grouped.size)
        assertEquals(listOf(localCard, remoteCard), grouped.first().members)
        assertEquals(4000L, grouped.first().representative.resumePositionMs)
        assertEquals(1000L, remoteCard.resumePositionMs)
        assertEquals(differentEpisode, grouped[1].representative)
        assertEquals(other, grouped[2].representative)
        assertEquals("KKPhim · Windows history", cs3ContinueWatchingSource(localCard, listOf(native), listOf(remote)))
    }
    @Test fun sameProviderCloudAndLocalCopiesShowOnlyLatestCompatiblePosition() {
        val old = assertNotNull(Cs3HistoryRow.from(entry())).copy(provider = "KKPhim",
            duration_ms = 2_600_000L, position_ms = 15_000L, last_watched = 1000L)
        val recent = old.copy(title_key = "c".repeat(64), episode_key = "d".repeat(64),
            position_ms = 776_000L, last_watched = 3000L)
        val alternate = old.copy(title_key = "e".repeat(64), episode_key = "f".repeat(64),
            provider = "NguonC", position_ms = 492_000L, last_watched = 2000L)
        val native = entry().copy(providerName = "kkphim", durationMs = 2_600_000L,
            lastPositionMs = 776_000L, lastUpdatedEpochMs = 3000L)
        val differentEdition = old.copy(title_key = "1".repeat(64), episode_key = "2".repeat(64),
            duration_ms = 5_200_000L)
        val rows = listOf(old, recent, alternate, differentEdition)
        val group = groupCs3ContinueWatching(rows.map { it.displayItem() } + native.toContinueWatchingItem(),
            listOf(native), rows).single()
        assertEquals(3, group.members.size)
        assertEquals(776_000L, group.representative.resumePositionMs)
        assertEquals(native.videoId, group.representative.videoId)
        assertTrue(group.members.any { it.durationMs == 5_200_000L })
        assertTrue(group.members.any { it.resumePositionMs == 492_000L })
    }
    @Test fun scopeSeparatesAccountsAndProfiles() {
        assertNotEquals(Cs3HistoryIdentity.scope("a", 1), Cs3HistoryIdentity.scope("a", 2))
        assertNotEquals(Cs3HistoryIdentity.scope("a", 1), Cs3HistoryIdentity.scope("b", 1))
    }
}
