package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DesktopCs3HistoryMatcherTest {
    private class Provider(
        override val id: String = "approved-fixture",
        override val historyAliases: Set<String> = setOf("Fixture TV"),
        private val duplicateTitle: Boolean = false,
        private val duplicateEpisode: Boolean = false,
        private val inferred: Boolean = false,
        private val year: Int? = null,
    ) : DesktopCs3Provider {
        override suspend fun search(query: String) = listOf(
            CloudStreamSearchItem(id, "title-a", "Phim thử", CloudStreamTvType.TvSeries, year = year),
        ) + if (duplicateTitle) listOf(CloudStreamSearchItem(id, "title-b", "Phim thử", CloudStreamTvType.TvSeries)) else emptyList()
        override suspend fun load(data: String) = CloudStreamLoadItem(id, data, "Phim thử", CloudStreamTvType.TvSeries,
            year = year, episodes = listOf(CloudStreamEpisode("opaque-y", "Tập 2", 1, 2, numberInferred = inferred),
                CloudStreamEpisode("opaque-x", "Tập 1", 1, 1)) +
                if (duplicateEpisode) listOf(CloudStreamEpisode("opaque-z", "Tập 2", 1, 2)) else emptyList())
        override suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource> =
            error("Matcher must not resolve media URLs or start playback")
    }
    private fun row() = Cs3HistoryRow("a".repeat(64), "b".repeat(64), "series", "Phim thử",
        provider = "Fixture TV", season = 1, episode = 2, position_ms = 3000, duration_ms = 90000,
        last_watched = 12345)

    @Test fun alternativeRequiresExactYearAndExplicitEpisode() = runTest {
        val provider = Provider(id = "other", year = 2023)
        val runtime = DesktopCs3Runtime(listOf(provider), StandardTestDispatcher(testScheduler))
        val episode = CloudStreamEpisode("original-two", "Tập 2", 1, 2)
        val original = CloudStreamLoadItem("original", "title", "Phim thử", CloudStreamTvType.TvSeries,
            year = 2023, episodes = listOf(episode))
        assertEquals("opaque-y", runtime.findCatalogAlternative(original, episode, "other")?.second?.data)
        assertEquals(null, runtime.findCatalogAlternative(original.copy(year = 2022), episode, "other"))
        assertEquals(null, runtime.findCatalogAlternative(original, episode.copy(numberInferred = true), "other"))
    }

    @Test fun exactEpisodeUsesOpaquePayloadNotListPosition() = runTest {
        val runtime = DesktopCs3Runtime(listOf(Provider()), StandardTestDispatcher(testScheduler))
        val candidate = assertIs<DesktopHistoryMatch.Candidate>(runtime.findHistoryCandidate(row()))
        assertEquals("opaque-y", candidate.episode?.data)
        assertEquals(3000L, candidate.positionMs)
    }
    @Test fun unknownProviderOrMissingEpisodeFailsClosed() = runTest {
        val runtime = DesktopCs3Runtime(listOf(Provider()), StandardTestDispatcher(testScheduler))
        assertIs<DesktopHistoryMatch.Unavailable>(runtime.findHistoryCandidate(row().copy(provider = "Unknown")))
        assertIs<DesktopHistoryMatch.Unavailable>(runtime.findHistoryCandidate(row().copy(season = 2)))
        assertIs<DesktopHistoryMatch.Unavailable>(runtime.findHistoryCandidate(row().copy(episode = null)))
        assertIs<DesktopHistoryMatch.Unavailable>(runtime.findHistoryCandidate(row().copy(provider = null)))
    }
    @Test fun ambiguityAndInferredEpisodeNeverAutoMatch() = runTest {
        for (p in listOf(Provider(duplicateTitle = true), Provider(duplicateEpisode = true), Provider(inferred = true))) {
            val runtime = DesktopCs3Runtime(listOf(p), StandardTestDispatcher(testScheduler))
            assertIs<DesktopHistoryMatch.Unavailable>(runtime.findHistoryCandidate(row()))
        }
        val runtime = DesktopCs3Runtime(listOf(Provider(), Provider(id = "other")), StandardTestDispatcher(testScheduler))
        assertIs<DesktopHistoryMatch.Unavailable>(runtime.findHistoryCandidate(row()))
    }

    @Test fun alternativeMatchesByTmdbIdAcrossDifferentTitles() = runTest {
        val target = object : DesktopCs3Provider {
            override val id = "kkphim"
            override suspend fun search(query: String) =
                if (query.equals("The Invisibles", ignoreCase = true)) {
                    listOf(CloudStreamSearchItem(id, "biet-doi-tang-hinh", "Biệt Đội Tàng Hình", CloudStreamTvType.TvSeries, year = 2023, originalName = "The Invisibles"))
                } else emptyList()
            override suspend fun load(data: String) = CloudStreamLoadItem(
                id, data, "Biệt Đội Tàng Hình", CloudStreamTvType.TvSeries,
                year = 2023, originalName = "The Invisibles", tmdbId = "tv:221557",
                episodes = listOf(CloudStreamEpisode("kk-23", "Tập 23", 1, 23)),
            )
            override suspend fun loadLinks(data: String) = emptyList<CloudStreamPlaybackSource>()
        }
        val runtime = DesktopCs3Runtime(listOf(target), StandardTestDispatcher(testScheduler))
        val ep = CloudStreamEpisode("nc-23", "23", 1, 23)
        val original = CloudStreamLoadItem(
            "nguonc", "the-invisibles", "The Invisibles", CloudStreamTvType.TvSeries,
            year = 2023, originalName = "The Invisibles", tmdbId = "tv:221557",
            episodes = listOf(ep),
        )
        assertEquals("kk-23", runtime.findCatalogAlternative(original, ep, "kkphim")?.second?.data)
    }
}
