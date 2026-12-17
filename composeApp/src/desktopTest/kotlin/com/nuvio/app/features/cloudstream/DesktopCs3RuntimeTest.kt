package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DesktopCs3RuntimeTest {
    @Test
    fun catalogCacheExpiresAndEvictsOldest() = runTest {
        var now = 0L
        val cache = DesktopCs3SearchCache(2, 10L) { now }
        val items = listOf(CloudStreamSearchItem("test", "id", "Movie", CloudStreamTvType.Movie))
        val first = "test" to "a"
        val second = "test" to "b"
        val third = "test" to "c"
        cache.put(first, items)
        cache.put(second, items)
        assertEquals(items, cache.get(first))
        cache.put(third, items)
        assertEquals(null, cache.get(second))
        now = 10L
        assertEquals(null, cache.get(first))
        assertEquals(null, cache.get(third))
    }

    @Test
    fun explicitSearchRetryBypassesCatalogCache() = runTest {
        var requests = 0
        val provider = object : DesktopCs3Provider {
            override val id = "test"
            override suspend fun search(query: String): List<CloudStreamSearchItem> {
                requests++
                return listOf(CloudStreamSearchItem(id, "item-$requests", "Movie", CloudStreamTvType.Movie))
            }
            override suspend fun load(data: String): CloudStreamLoadItem = error("unused")
            override suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource> = error("unused")
        }
        val runtime = DesktopCs3Runtime(listOf(provider), StandardTestDispatcher(testScheduler))
        val first = runtime.search("test", "Movie")
        assertEquals(first, runtime.search("test", "Movie"))
        assertEquals(1, requests)
        val refreshed = assertIs<DesktopCs3Result.Success<List<CloudStreamSearchItem>>>(runtime.search("test", "Movie", refresh = true))
        assertEquals("item-2", refreshed.value.single().data)
        assertEquals(refreshed, runtime.search("test", "Movie"))
        assertEquals(2, requests)
    }

    @Test
    fun preservesEpisodePayloadAcrossSorting() = runTest {
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3FixtureProvider), StandardTestDispatcher(testScheduler))
        val search = assertIs<DesktopCs3Result.Success<List<CloudStreamSearchItem>>>(
            runtime.search("builtin-fixture", "Desktop"))
        val loaded = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(runtime.load(search.value.single())).value
        assertEquals(listOf(1,2,3), loaded.episodes.map { it.episode })
        assertEquals(listOf("fixture:blue", "fixture:red", "fixture:green"), loaded.episodes.map { it.data })
        loaded.episodes.zip(listOf("blue", "red", "green")).forEach { (episode, color) ->
            val sources = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(runtime.resolve(loaded, episode))
            assertEquals("https://media.example.invalid/$color.mp4", sources.value.single().url)
        }
        assertIs<DesktopCs3Result.Failure>(runtime.resolve(loaded))
        assertIs<DesktopCs3Result.Failure>(runtime.resolve(loaded, loaded.episodes.first().copy(data = "fixture:red")))
        assertIs<DesktopCs3Result.Failure>(runtime.search("unregistered", "Desktop"))
    }

    @Test
    fun timesOutAndPropagatesCallerCancellation() = runTest {
        val runtime = DesktopCs3Runtime(listOf(object : DesktopCs3Provider {
            override val id = "slow"
            override suspend fun search(query: String): List<CloudStreamSearchItem> = awaitCancellation()
            override suspend fun load(data: String): CloudStreamLoadItem = error("unused")
            override suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource> = error("unused")
        }), StandardTestDispatcher(testScheduler), 100)
        assertEquals("Provider timed out.",
            assertIs<DesktopCs3Result.Failure>(runtime.search("slow", "x")).message)
        val caller = async { runtime.search("slow", "x") }
        caller.cancelAndJoin()
        assertTrue(caller.isCancelled)
    }

    @Test
    fun rejectsUnsafeLinksAndProviderMismatch() = runTest {
        val provider = object : DesktopCs3Provider {
            override val id = "test"
            override suspend fun search(query: String) =
                listOf(CloudStreamSearchItem("other", "id", "name", CloudStreamTvType.Movie))
            override suspend fun load(data: String) = CloudStreamLoadItem(id, data, "Movie", CloudStreamTvType.Movie)
            override suspend fun loadLinks(data: String) = listOf(
                CloudStreamPlaybackSource("bad", "file:///secret"),
                CloudStreamPlaybackSource("bad", "https://user:pass@example.invalid/movie"),
                CloudStreamPlaybackSource("bad subtitle", "https://example.invalid/video",
                    subtitles = listOf(CloudStreamSubtitle("file:///secret", "en"))),
                CloudStreamPlaybackSource("good", "https://example.invalid/video"),
            )
        }
        val runtime = DesktopCs3Runtime(listOf(provider), StandardTestDispatcher(testScheduler))
        assertIs<DesktopCs3Result.Failure>(runtime.search("test", "x"))
        val movie = CloudStreamLoadItem("test", "id", "Movie", CloudStreamTvType.Movie)
        val result = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(runtime.resolve(movie))
        assertEquals(listOf("good"), result.value.map { it.name })
    }
}
