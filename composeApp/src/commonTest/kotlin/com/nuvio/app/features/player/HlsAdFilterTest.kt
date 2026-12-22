package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HlsAdFilterTest {
    @Test
    fun removesMidRollDiscontinuityAdAndResolvesRelativeUrls() {
        val playlist = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:10")
            appendLine("#EXTINF:120.0,")
            appendLine("seg-main-1.ts")
            appendLine("#EXT-X-DISCONTINUITY")
            appendLine("#EXTINF:15.0,")
            appendLine("https://ads.example.invalid/ad-1.ts")
            appendLine("#EXT-X-DISCONTINUITY")
            appendLine("#EXTINF:150.0,")
            appendLine("/cdn/seg-main-2.ts")
            appendLine("#EXT-X-ENDLIST")
        }

        val filtered = HlsDiscontinuityAdFilter.filterMediaPlaylist(
            content = playlist,
            baseUrl = "https://cdn.example.invalid/hls/2000kb/index.m3u8",
        )
        assertNotNull(filtered)
        assertFalse(filtered.contains("ads.example.invalid"))
        assertTrue(filtered.contains("https://cdn.example.invalid/hls/2000kb/seg-main-1.ts"))
        assertTrue(filtered.contains("https://cdn.example.invalid/cdn/seg-main-2.ts"))
    }

    @Test
    fun preservesStickyKeyAndMapAcrossRemovedPreRollOrMidRollAd() {
        val playlist = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:7")
            appendLine("#EXT-X-TARGETDURATION:10")
            appendLine("#EXT-X-MAP:URI=\"init.mp4\"")
            appendLine("#EXT-X-KEY:METHOD=AES-128,URI=\"enc.key\"")
            appendLine("#EXTINF:15.0,")
            appendLine("preroll-ad.m4s")
            appendLine("#EXT-X-DISCONTINUITY")
            appendLine("#EXTINF:180.0,")
            appendLine("main-1.m4s")
            appendLine("#EXT-X-ENDLIST")
        }

        val filtered = HlsDiscontinuityAdFilter.filterMediaPlaylist(
            content = playlist,
            baseUrl = "https://cdn.example.invalid/hls/index.m3u8",
        )
        assertNotNull(filtered)
        assertFalse(filtered.contains("preroll-ad.m4s"))
        assertTrue(filtered.contains("""#EXT-X-MAP:URI="https://cdn.example.invalid/hls/init.mp4""""))
        assertTrue(filtered.contains("""#EXT-X-KEY:METHOD=AES-128,URI="https://cdn.example.invalid/hls/enc.key""""))
        assertTrue(filtered.contains("https://cdn.example.invalid/hls/main-1.m4s"))
    }

    @Test
    fun resolveAllMediaUrlsResolvesRelativeKeyMapAndSegments() {
        val playlist = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-MAP:URI=\"init.mp4\"")
            appendLine("#EXT-X-KEY:METHOD=AES-128,URI=\"/keys/k.key\"")
            appendLine("#EXTINF:10.0,")
            appendLine("seg0.ts")
            appendLine("#EXT-X-ENDLIST")
        }
        val resolved = HlsDiscontinuityAdFilter.resolveAllMediaUrls(
            content = playlist,
            baseUrl = "https://cdn.example.invalid/hls/index.m3u8",
        )
        assertTrue(resolved.contains("""URI="https://cdn.example.invalid/hls/init.mp4""""))
        assertTrue(resolved.contains("""URI="https://cdn.example.invalid/keys/k.key""""))
        assertTrue(resolved.contains("https://cdn.example.invalid/hls/seg0.ts"))
    }

    @Test
    fun returnsNullWhenNoAdDiscontinuityPresent() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:120.0,
            seg1.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        assertNull(HlsDiscontinuityAdFilter.filterMediaPlaylist(playlist, "https://cdn.example.invalid/index.m3u8"))
    }

    @Test
    fun doesNotStripShortTrailers() {
        val trailer = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:20.0,
            part1.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:15.0,
            part2.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        assertNull(HlsDiscontinuityAdFilter.filterMediaPlaylist(trailer, "https://cdn.example.invalid/trailer.m3u8"))
    }
}
