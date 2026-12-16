package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudStreamCatalogTest {
    @Test
    fun resolvesRedirectsAndDoesNotFetchDex() = runTest {
        val requests = mutableListOf<String>()
        val catalog = CloudStreamCatalogLoader { url ->
            requests += url
            when (requests.size) {
                1 -> CloudStreamCatalogResponse("https://example.test/branch/movie/repo.json",
                    """{"name":"Test","pluginLists":["plugins.json"]}""")
                2 -> CloudStreamCatalogResponse("https://cdn.example.test/catalog/plugins.json",
                    """[{"internalName":"test","name":"Test Provider","url":"test.cs3","version":2}]""")
                else -> error("Plugin payload must never be fetched by metadata catalog")
            }
        }.load("https://short.example.test/repo")
        assertEquals("https://short.example.test/repo", requests[0])
        assertEquals("https://example.test/branch/movie/plugins.json", requests[1])
        assertEquals("https://cdn.example.test/catalog/test.cs3", catalog.plugins.single().packageUrl)
        assertFalse(CloudStreamCompatibilityResolver.resolve(catalog.plugins.single()).isRunnable)
        assertEquals(2, requests.size)
    }

    @Test
    fun episodeNormalizationPreservesOpaquePayload() {
        val raw = CloudStreamLoadItem("provider", "title", "Series", CloudStreamTvType.Movie,
            episodes = listOf(CloudStreamEpisode("b", "Tập 2", episode = 2),
                CloudStreamEpisode("a", "Tập 1", episode = 1)))
        val normalized = raw.normalizedEpisodeMetadata()
        assertEquals(listOf("a", "b"), normalized.episodes.map { it.data })
        assertTrue(normalized.episodes.size == 2)
    }
}
