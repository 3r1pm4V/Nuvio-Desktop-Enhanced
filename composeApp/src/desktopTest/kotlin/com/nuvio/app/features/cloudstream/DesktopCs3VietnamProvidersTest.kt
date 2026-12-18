package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopCs3VietnamProvidersTest {
    private val kkPhimSearchJson = """
        {
          "status": "success",
          "data": {
            "items": [
              {
                "name": "LEGO ONE PIECE",
                "slug": "lego-one-piece",
                "type": "hoathinh",
                "poster_url": "uploads/movies/lego-poster.webp",
                "year": 2026
              }
            ]
          }
        }
    """.trimIndent()

    private val kkPhimSeriesDetailJson = """
        {
          "movie": {
            "name": "LEGO ONE PIECE",
            "slug": "lego-one-piece",
            "type": "hoathinh",
            "content": "Demo series",
            "poster_url": "https://phimimg.com/uploads/movies/lego-poster.webp",
            "year": 2026,
            "tmdb": { "season": 1 }
          },
          "episodes": [
            {
              "server_name": "Vietsub",
              "server_data": [
                { "name": "Tập 01", "slug": "tap-01", "link_m3u8": "https://cdn.example.invalid/ep1-vs.m3u8" },
                { "name": "Tập 02", "slug": "tap-02", "link_m3u8": "https://cdn.example.invalid/ep2-vs.m3u8" }
              ]
            },
            {
              "server_name": "Lồng Tiếng",
              "server_data": [
                { "name": "Tập 01", "slug": "tap-01", "link_m3u8": "https://cdn.example.invalid/ep1-lt.m3u8" },
                { "name": "Tập 02", "slug": "tap-02", "link_m3u8": "https://cdn.example.invalid/ep2-lt.m3u8" }
              ]
            }
          ]
        }
    """.trimIndent()

    private val kkPhimMovieDetailJson = """
        {
          "movie": {
            "name": "Phim Lẻ Mẫu",
            "slug": "phim-le-mau",
            "type": "single",
            "poster_url": "https://phimimg.com/poster.webp",
            "year": 2025
          },
          "episodes": [
            {
              "server_name": "Vietsub",
              "server_data": [
                { "name": "Full", "slug": "full", "link_m3u8": "https://cdn.example.invalid/movie.m3u8" }
              ]
            }
          ]
        }
    """.trimIndent()

    private val nguonCSearchJson = """
        {
          "status": "success",
          "items": [
            {
              "name": "Đảo Hải Tặc",
              "slug": "dao-hai-tac",
              "year": 2024,
              "total_episodes": 2,
              "current_episode": "Tập 2",
              "poster_url": "https://phim.nguonc.com/poster.webp"
            }
          ]
        }
    """.trimIndent()

    private val nguonCSeriesDetailJson = """
        {
          "movie": {
            "name": "Đảo Hải Tặc",
            "slug": "dao-hai-tac",
            "year": 2024,
            "total_episodes": 2,
            "poster_url": "https://phim.nguonc.com/poster.webp",
            "category": {
              "1": { "list": [{ "name": "Phim bộ" }] }
            },
            "episodes": [
              {
                "server_name": "Vietsub #1",
                "items": [
                  { "name": "1", "slug": "tap-1", "m3u8": "https://stream.example.invalid/nc-ep1.m3u8", "embed": "https://embed.example.invalid/1" },
                  { "name": "2", "slug": "tap-2", "embed": "https://embed.example.invalid/2" }
                ]
              }
            ]
          }
        }
    """.trimIndent()

    @Test
    fun kkPhimSearchLoadResolveAndHistoryMatch() = runTest {
        val port = KkPhimPortSource { url ->
            when {
                url.contains("/v1/api/tim-kiem") -> kkPhimSearchJson
                url.endsWith("/phim/lego-one-piece") -> kkPhimSeriesDetailJson
                else -> error("Unexpected URL: $url")
            }
        }
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(port)), StandardTestDispatcher(testScheduler))

        val search = assertIs<DesktopCs3Result.Success<List<CloudStreamSearchItem>>>(
            runtime.search("kkphim", "lego")
        ).value
        assertEquals(1, search.size)
        assertEquals("https://phimimg.com/uploads/movies/lego-poster.webp", search.single().posterUrl)

        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(runtime.load(search.single())).value
        assertEquals(2, detail.episodes.size)
        assertEquals(listOf(1, 2), detail.episodes.map { it.episode })

        val ep2Links = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(
            runtime.resolve(detail, detail.episodes[1])
        ).value
        assertEquals(
            listOf("https://cdn.example.invalid/ep2-vs.m3u8", "https://cdn.example.invalid/ep2-lt.m3u8"),
            ep2Links.map { it.url },
        )

        val row = Cs3HistoryRow(
            episode_key = "a".repeat(64),
            title_key = "b".repeat(64),
            content_type = "series",
            title = "LEGO ONE PIECE",
            provider = "KKPhim",
            season = 1,
            episode = 2,
            position_ms = 60_000,
            duration_ms = 1_200_000,
            last_watched = 12345,
        )
        val matched = assertIs<DesktopHistoryMatch.Candidate>(runtime.findHistoryCandidate(row))
        assertEquals(2, matched.episode?.episode)
    }

    @Test
    fun kkPhimSingleMovieResolvesDirectly() = runTest {
        val port = KkPhimPortSource { url ->
            if (url.endsWith("/phim/phim-le-mau")) kkPhimMovieDetailJson else error("Unexpected URL: $url")
        }
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(port)), StandardTestDispatcher(testScheduler))
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(
            runtime.load(CloudStreamSearchItem("kkphim", "phim-le-mau", "Phim Lẻ Mẫu", CloudStreamTvType.Movie))
        ).value
        assertTrue(detail.episodes.isEmpty())
        val links = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(runtime.resolve(detail)).value
        assertEquals("https://cdn.example.invalid/movie.m3u8", links.single().url)
    }

    @Test
    fun nguonCRetryReReadsCurrentDirectSource() = runTest {
        var detailJson = nguonCSeriesDetailJson
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(NguonCPortSource { detailJson })),
            StandardTestDispatcher(testScheduler))
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(
            runtime.load(CloudStreamSearchItem("nguonc", "dao-hai-tac", "Đảo Hải Tặc", CloudStreamTvType.TvSeries))
        ).value
        assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, detail.episodes[1]))
        detailJson = detailJson.replace(
            "\"embed\": \"https://embed.example.invalid/2\"",
            "\"m3u8\": \"https://stream.example.invalid/nc-ep2.m3u8\"")
        val sources = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(
            runtime.resolve(detail, detail.episodes[1])).value
        assertEquals("https://stream.example.invalid/nc-ep2.m3u8", sources.single().url)
    }

    @Test
    fun nguonCResolvesDirectM3u8AndRejectsEmbedOnly() = runTest {
        val port = NguonCPortSource { url ->
            when {
                url.contains("/api/films/search") -> nguonCSearchJson
                url.endsWith("/api/film/dao-hai-tac") -> nguonCSeriesDetailJson
                else -> error("Unexpected URL: $url")
            }
        }
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(port)), StandardTestDispatcher(testScheduler))

        val search = assertIs<DesktopCs3Result.Success<List<CloudStreamSearchItem>>>(
            runtime.search("nguonc", "dao hai tac")
        ).value
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(runtime.load(search.single())).value
        assertEquals(2, detail.episodes.size)

        val ep1Links = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(
            runtime.resolve(detail, detail.episodes[0])
        ).value
        assertEquals("https://stream.example.invalid/nc-ep1.m3u8", ep1Links.single().url)

        val ep2Links = runtime.resolve(detail, detail.episodes[1])
        val unsupported = assertIs<DesktopCs3Result.Failure>(ep2Links)
        assertTrue(unsupported.message.contains("Embed-only"))

        val row = Cs3HistoryRow(
            episode_key = "c".repeat(64),
            title_key = "d".repeat(64),
            content_type = "series",
            title = "Đảo Hải Tặc",
            provider = "Nguồn C",
            season = 1,
            episode = 1,
            position_ms = 45_000,
            duration_ms = 1_400_000,
            last_watched = 12345,
        )
        val matched = assertIs<DesktopHistoryMatch.Candidate>(runtime.findHistoryCandidate(row))
        assertEquals(1, matched.episode?.episode)
    }

    @Test
    fun nguonCCompletedSeriesSearchAndCategoryYear() = runTest {
        val searchJson = nguonCSearchJson.replace("Tập 2", "FULL")
            .replace("\"poster_url\": \"https://phim.nguonc.com/poster.webp\"", "\"thumb_url\": {\"unexpected\": true}")
        val detailJson = nguonCSeriesDetailJson.replace("\"year\": 2024,", "")
            .replace("\"1\": { \"list\": [{ \"name\": \"Phim bộ\" }] }",
                "\"1\": { \"list\": [{ \"name\": \"Phim bộ\" }] }, \"3\": { \"list\": [{ \"name\": \"2024\" }] }")
        val port = NguonCPortSource { url -> if (url.contains("/search?")) searchJson else detailJson }
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(port)), StandardTestDispatcher(testScheduler))
        val search = assertIs<DesktopCs3Result.Success<List<CloudStreamSearchItem>>>(runtime.search("nguonc", "dao")).value.single()
        assertEquals(CloudStreamTvType.TvSeries, search.type)
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(runtime.load(search)).value
        assertEquals(2024, detail.year)
        assertEquals(2, detail.episodes.size)
    }

    @Test
    fun nguonCResolutionReportsSpecificFailuresWithoutExposingPayload() = runTest {
        var detailJson = nguonCSeriesDetailJson
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(NguonCPortSource { detailJson })),
            StandardTestDispatcher(testScheduler))
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(
            runtime.load(CloudStreamSearchItem("nguonc", "dao-hai-tac", "Sample", CloudStreamTvType.TvSeries))
        ).value
        val episode = detail.episodes[1]
        val embed = assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, episode))
        assertEquals(NguonCSourceIssue.EmbedOnly.message, embed.message)
        detailJson = nguonCSeriesDetailJson.replace("\"tap-2\"", "\"tap-3\"")
        assertEquals(NguonCSourceIssue.EpisodeMissing.message,
            assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, episode)).message)
        detailJson = nguonCSeriesDetailJson.replace("\"embed\": \"https://embed.example.invalid/2\"",
            "\"m3u8\": \"http://example.invalid/private-token\"")
        val invalid = assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, episode))
        assertEquals(NguonCSourceIssue.InvalidDirect.message, invalid.message)
        assertTrue(!invalid.message.contains("private-token"))
        detailJson = nguonCSeriesDetailJson.replace("\"tap-1\"", "\"tap-2\"")
        assertEquals(NguonCSourceIssue.AmbiguousEpisode.message,
            assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, episode)).message)
        detailJson = nguonCSeriesDetailJson.replace("\"embed\": \"https://embed.example.invalid/2\"",
            "\"m3u8\": null")
        assertEquals(NguonCSourceIssue.NoDirect.message,
            assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, episode)).message)
    }

    @Test
    fun kkPhimRefreshesExpiredLinksBeforePlaybackAndDeduplicates() = runTest {
        var detailJson = kkPhimSeriesDetailJson
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(KkPhimPortSource { detailJson })),
            StandardTestDispatcher(testScheduler))
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(
            runtime.load(CloudStreamSearchItem("kkphim", "lego-one-piece", "Sample", CloudStreamTvType.TvSeries))).value
        detailJson = detailJson.replace("ep2-vs.m3u8", "ep2-new.m3u8").replace("ep2-lt.m3u8", "ep2-new.m3u8")
        val result = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(
            runtime.resolve(detail, detail.episodes[1])).value
        assertEquals(listOf("https://cdn.example.invalid/ep2-new.m3u8"), result.map { it.url })
        assertTrue(result.single().isHls)
    }

    @Test
    fun nguonCDirectFieldAliasDoesNotTreatEmbedAsMedia() = runTest {
        val detailJson = nguonCSeriesDetailJson.replace(
            "\"embed\": \"https://embed.example.invalid/2\"",
            "\"link_m3u8\": \"https://stream.example.invalid/direct-2.m3u8\", \"embed\": \"https://embed.example.invalid/2\"")
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(NguonCPortSource { detailJson })),
            StandardTestDispatcher(testScheduler))
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(
            runtime.load(CloudStreamSearchItem("nguonc", "dao-hai-tac", "Sample", CloudStreamTvType.TvSeries))).value
        val result = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(
            runtime.resolve(detail, detail.episodes[1])).value
        assertEquals("https://stream.example.invalid/direct-2.m3u8", result.single().url)
        assertTrue(result.single().isHls)
    }

    @Test
    fun nguonCServerDataAliasPreservesEpisodeIdentityAndDirectPlayback() = runTest {
        val json = nguonCSeriesDetailJson.replace("\"items\"", "\"items\": [], \"server_data\"")
            .replace("\"embed\"", "\"link_embed\"")
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(NguonCPortSource { json })),
            StandardTestDispatcher(testScheduler))
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(
            runtime.load(CloudStreamSearchItem("nguonc", "dao-hai-tac", "Sample", CloudStreamTvType.TvSeries))).value
        assertEquals(listOf("dao-hai-tac\ntap-1", "dao-hai-tac\ntap-2"), detail.episodes.map { it.data })
        val sources = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(
            runtime.resolve(detail, detail.episodes[0])).value
        assertEquals("https://stream.example.invalid/nc-ep1.m3u8", sources.single().url)
        assertEquals(NguonCSourceIssue.EmbedOnly.message,
            assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, detail.episodes[1])).message)
    }

    @Test
    fun nguonCOfficialTitlePageAcceptsOnlyProviderSlug() {
        assertEquals("https://phim.nguonc.com/phim/dao-hai-tac", nguonCOfficialTitlePage("nguonc", "dao-hai-tac"))
        assertNull(nguonCOfficialTitlePage("kkphim", "dao-hai-tac"))
        assertNull(nguonCOfficialTitlePage("nguonc", "../escape"))
        assertNull(nguonCOfficialTitlePage("nguonc", "https://example.invalid/"))
        assertNull(nguonCOfficialTitlePage("nguonc", "slug?secret=x"))
    }
    @Test
    fun nguonCEmbedChoiceIsSeparateAndBoundToSelectedEpisode() = runTest {
        val embedUrl = "https://embed11.streamc.xyz/embed.php?hash=" + "a".repeat(32)
        var json = nguonCSeriesDetailJson.replace("https://embed.example.invalid/2", embedUrl)
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(NguonCPortSource { json })),
            StandardTestDispatcher(testScheduler))
        val detail = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(
            runtime.load(CloudStreamSearchItem("nguonc", "dao-hai-tac", "Sample", CloudStreamTvType.TvSeries))).value
        assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(runtime.resolve(detail, detail.episodes[0]))
        val embed = assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, detail.episodes[1]))
        assertEquals(NguonCSourceIssue.EmbedOnly.message, embed.message)
        assertEquals(embedUrl, embed.embedChoices.single().url)
        for (invalid in listOf(embedUrl + "&extra=1", embedUrl.replace("streamc.xyz", "streamc.xyz.invalid"),
            embedUrl.replace("https:", "http:"), embedUrl + "#fragment")) {
            assertTrue(!isAllowedStreamCEmbed(invalid))
            json = nguonCSeriesDetailJson.replace("https://embed.example.invalid/2", invalid)
            assertTrue(assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, detail.episodes[1])).embedChoices.isEmpty())
        }
        json = nguonCSeriesDetailJson.replace("https://embed.example.invalid/2", embedUrl)
            .replace("\"tap-1\"", "\"tap-2\"")
        assertTrue(assertIs<DesktopCs3Result.Failure>(runtime.resolve(detail, detail.episodes[1])).embedChoices.isEmpty())
    }

}
