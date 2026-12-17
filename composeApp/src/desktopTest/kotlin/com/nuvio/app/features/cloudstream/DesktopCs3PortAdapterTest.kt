package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DesktopCs3PortAdapterTest {
    private class EpisodePort : PortedMainApi() {
        override val providerId = "test.port"
        var requested: String? = null
        override suspend fun search(query: String) =
            listOf(PortedSearch("Port demo", "title-key", CloudStreamTvType.TvSeries))
        override suspend fun load(data: String) = PortedTitle(
            "Port demo", data, CloudStreamTvType.TvSeries,
            episodes = listOf(CloudStreamEpisode("opaque-b", "Episode 2", 1, 2),
                CloudStreamEpisode("opaque-a", "Episode 1", 1, 1)),
        )
        override suspend fun loadLinks(data: String, subtitleCallback: (CloudStreamSubtitle) -> Unit,
            callback: (CloudStreamPlaybackSource) -> Unit): Boolean {
            requested = data
            callback(CloudStreamPlaybackSource("Fixture", "https://media.example.invalid/a.mp4",
                headers = mapOf("User-Agent" to "Fixture")))
            subtitleCallback(CloudStreamSubtitle("https://media.example.invalid/a.vtt", "vi"))
            return true
        }
    }

    @Test fun portPreservesOpaqueEpisodeAndLinkMetadata() = runTest {
        val port = EpisodePort()
        val runtime = DesktopCs3Runtime(listOf(DesktopCs3PortAdapter(port)), StandardTestDispatcher(testScheduler))
        val items = assertIs<DesktopCs3Result.Success<List<CloudStreamSearchItem>>>(runtime.search(port.providerId, "Port")).value
        val title = assertIs<DesktopCs3Result.Success<CloudStreamLoadItem>>(runtime.load(items.single())).value
        assertEquals(listOf("opaque-a", "opaque-b"), title.episodes.map { it.data })
        val link = assertIs<DesktopCs3Result.Success<List<CloudStreamPlaybackSource>>>(
            runtime.resolve(title, title.episodes.first())).value.single()
        assertEquals("opaque-a", port.requested)
        assertEquals("Fixture", link.headers["User-Agent"])
        assertEquals("vi", link.subtitles.single().language)
    }

    @Test fun existingOpenMediaIdentityAndDescriptorUnchanged() = runTest {
        val adapter = DesktopCs3PortAdapter(OpenMediaPortSource)
        val row = adapter.search("Bunny").single()
        assertEquals(Cs3OpenMedia.providerId, row.providerId)
        assertEquals(Cs3OpenMedia.contentId, row.data)
        assertEquals(Cs3OpenMedia.contentId, adapter.load(row.data).data)
        assertEquals(listOf(Cs3OpenMedia.source), adapter.loadLinks(row.data))
        assertTrue(adapter.loadLinks("unknown").isEmpty())
    }
}
