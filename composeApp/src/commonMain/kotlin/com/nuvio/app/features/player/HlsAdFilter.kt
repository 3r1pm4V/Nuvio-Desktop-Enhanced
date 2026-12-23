package com.nuvio.app.features.player

internal object HlsDiscontinuityAdFilter {
    private const val MIN_MAIN_BLOCK_SECONDS = 120.0
    private const val MAX_AD_BLOCK_SECONDS = 65.0
    private const val MAX_PREROLL_AD_SECONDS = 45.0
    private val uriAttrRegex = Regex("""URI="([^"]+)"""")

    fun isMasterPlaylist(content: String): Boolean =
        content.lineSequence().any { it.trimStart().startsWith("#EXT-X-STREAM-INF") }

    fun rewriteMasterPlaylist(
        content: String,
        baseUrl: String,
        registerVariant: (absoluteUrl: String) -> String,
    ): String {
        val out = StringBuilder(content.length + 256)
        var expectVariantUrl = false
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                out.append('\n')
                continue
            }
            if (trimmed.startsWith("#")) {
                val rewritten = when {
                    trimmed.startsWith("#EXT-X-MEDIA:") && trimmed.contains("URI=\"") ->
                        uriAttrRegex.replace(line) { match ->
                            val abs = resolveUrl(baseUrl, match.groupValues[1])
                            "URI=\"${registerVariant(abs)}\""
                        }
                    trimmed.startsWith("#EXT-X-SESSION-KEY:") && trimmed.contains("URI=\"") ->
                        resolveTagUriAttribute(line, baseUrl)
                    else -> line
                }
                out.append(rewritten).append('\n')
                expectVariantUrl = trimmed.startsWith("#EXT-X-STREAM-INF")
            } else if (expectVariantUrl) {
                val abs = resolveUrl(baseUrl, trimmed)
                out.append(registerVariant(abs)).append('\n')
                expectVariantUrl = false
            } else {
                out.append(resolveUrl(baseUrl, trimmed)).append('\n')
            }
        }
        return out.toString()
    }

    /**
     * Resolves all relative segment, #EXT-X-KEY, and #EXT-X-MAP URIs in a media playlist
     * against [baseUrl] so proxied variants never resolve relative paths against 127.0.0.1.
     */
    fun resolveAllMediaUrls(content: String, baseUrl: String): String {
        val out = StringBuilder(content.length + 256)
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            val trimmed = line.trim()
            val resolved = when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("#") -> resolveTagUriAttribute(line, baseUrl)
                else -> resolveUrl(baseUrl, trimmed)
            }
            out.append(resolved).append('\n')
        }
        return out.toString()
    }

    /**
     * Returns a filtered media playlist with short mid-roll/pre-roll #EXT-X-DISCONTINUITY
     * ad blocks removed, sticky #EXT-X-KEY / #EXT-X-MAP tags preserved, and all remaining
     * URLs resolved to absolute URLs, or null if no ad blocks were detected.
     */
    fun filterMediaPlaylist(content: String, baseUrl: String): String? {
        if (!content.contains("#EXT-X-DISCONTINUITY") || !content.contains("#EXTINF:")) return null
        val lines = content.lineSequence().map { it.trimEnd('\r') }.toList()
        val header = mutableListOf<String>()
        val footer = mutableListOf<String>()
        val blocks = mutableListOf<Block>()

        var currentBlockLines = mutableListOf<String>()
        var currentDuration = 0.0
        var inSegments = false

        fun flushBlock() {
            if (currentBlockLines.isNotEmpty()) {
                blocks += Block(currentBlockLines, currentDuration)
                currentBlockLines = mutableListOf()
                currentDuration = 0.0
            }
        }

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed == "#EXT-X-ENDLIST") {
                flushBlock()
                footer += line
                continue
            }
            if (trimmed == "#EXT-X-DISCONTINUITY") {
                inSegments = true
                flushBlock()
                continue
            }
            if (!inSegments && (trimmed.startsWith("#EXTM3U") ||
                    trimmed.startsWith("#EXT-X-VERSION") ||
                    trimmed.startsWith("#EXT-X-TARGETDURATION") ||
                    trimmed.startsWith("#EXT-X-MEDIA-SEQUENCE") ||
                    trimmed.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE") ||
                    trimmed.startsWith("#EXT-X-PLAYLIST-TYPE") ||
                    trimmed.startsWith("#EXT-X-INDEPENDENT-SEGMENTS") ||
                    trimmed.startsWith("#EXT-X-ALLOW-CACHE"))
            ) {
                header += line
                continue
            }
            inSegments = true
            if (trimmed.startsWith("#EXTINF:")) {
                val sec = trimmed.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                currentDuration += sec.coerceAtLeast(0.0)
            }
            currentBlockLines += line
        }
        flushBlock()

        if (blocks.size < 2) return null
        val maxDuration = blocks.maxOfOrNull { it.durationSec } ?: 0.0
        if (maxDuration < MIN_MAIN_BLOCK_SECONDS) return null

        var activeKeyLine: String? = null
        var activeMapLine: String? = null
        val kept = mutableListOf<KeptBlock>()
        var removedCount = 0
        var removedLeadingSegments = 0
        var removedLeadingDiscontinuities = 0
        var removedSinceLastKept = false

        blocks.forEachIndexed { index, block ->
            val isAd = block.durationSec in 0.1..MAX_AD_BLOCK_SECONDS &&
                (index > 0 || block.durationSec <= MAX_PREROLL_AD_SECONDS)

            val blockKeyAtStart = activeKeyLine
            val blockMapAtStart = activeMapLine
            var blockDeclaresKey = false
            var blockDeclaresMap = false

            for (raw in block.lines) {
                val t = raw.trim()
                if (t.startsWith("#EXT-X-KEY:")) {
                    activeKeyLine = resolveTagUriAttribute(raw, baseUrl)
                    if (!blockDeclaresKey && !isFirstSegmentSeen(block.lines, raw)) blockDeclaresKey = true
                } else if (t.startsWith("#EXT-X-MAP:")) {
                    activeMapLine = resolveTagUriAttribute(raw, baseUrl)
                    if (!blockDeclaresMap && !isFirstSegmentSeen(block.lines, raw)) blockDeclaresMap = true
                }
            }

            if (isAd) {
                removedCount++
                removedSinceLastKept = true
                if (kept.isEmpty()) {
                    removedLeadingSegments += block.lines.count { it.trim().startsWith("#EXTINF:") }
                    if (index > 0) removedLeadingDiscontinuities++
                }
                // Keep initial key/map if declared before the first kept block (e.g. pre-roll),
                // otherwise restore the pre-ad main stream key/map.
                if (blockKeyAtStart != null) activeKeyLine = blockKeyAtStart
                if (blockMapAtStart != null) activeMapLine = blockMapAtStart
            } else {
                kept += KeptBlock(
                    lines = block.lines,
                    inheritedKey = if (removedSinceLastKept && !blockDeclaresKey) activeKeyLine else null,
                    inheritedMap = if (removedSinceLastKept && !blockDeclaresMap) activeMapLine else null,
                )
                removedSinceLastKept = false
            }
        }
        if (removedCount == 0 || kept.isEmpty()) return null

        val out = StringBuilder(content.length)
        header.forEach { rawHeader ->
            val trimmed = rawHeader.trim()
            val adjusted = when {
                removedLeadingSegments > 0 && trimmed.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    val seq = trimmed.removePrefix("#EXT-X-MEDIA-SEQUENCE:").trim().toLongOrNull()
                    if (seq != null) "#EXT-X-MEDIA-SEQUENCE:${seq + removedLeadingSegments}" else rawHeader
                }
                removedLeadingDiscontinuities > 0 && trimmed.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE:") -> {
                    val seq = trimmed.removePrefix("#EXT-X-DISCONTINUITY-SEQUENCE:").trim().toLongOrNull()
                    if (seq != null) "#EXT-X-DISCONTINUITY-SEQUENCE:${seq + removedLeadingDiscontinuities}" else rawHeader
                }
                else -> rawHeader
            }
            out.append(adjusted).append('\n')
        }
        kept.forEachIndexed { idx, block ->
            if (idx > 0) out.append("#EXT-X-DISCONTINUITY\n")
            block.inheritedKey?.let { out.append(it).append('\n') }
            block.inheritedMap?.let { out.append(it).append('\n') }
            block.lines.forEach { raw ->
                val trimmed = raw.trim()
                val resolvedLine = when {
                    trimmed.isEmpty() -> raw
                    trimmed.startsWith("#") -> resolveTagUriAttribute(raw, baseUrl)
                    else -> resolveUrl(baseUrl, trimmed)
                }
                out.append(resolvedLine).append('\n')
            }
        }
        footer.forEach { out.append(it).append('\n') }
        return out.toString()
    }

    private fun isFirstSegmentSeen(lines: List<String>, targetLine: String): Boolean {
        for (raw in lines) {
            if (raw === targetLine) return false
            val t = raw.trim()
            if (t.isNotEmpty() && !t.startsWith("#")) return true
        }
        return false
    }

    private fun resolveTagUriAttribute(line: String, baseUrl: String): String {
        val trimmed = line.trim()
        val hasUri = (trimmed.startsWith("#EXT-X-KEY:") ||
            trimmed.startsWith("#EXT-X-MAP:") ||
            trimmed.startsWith("#EXT-X-PART:") ||
            trimmed.startsWith("#EXT-X-PRELOAD-HINT:") ||
            trimmed.startsWith("#EXT-X-SESSION-KEY:")) &&
            trimmed.contains("URI=\"")
        if (!hasUri) return line
        return uriAttrRegex.replace(line) { match ->
            "URI=\"${resolveUrl(baseUrl, match.groupValues[1])}\""
        }
    }

    internal fun resolveUrl(baseUrl: String, ref: String): String {
        val trimmed = ref.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        val schemeEnd = baseUrl.indexOf("://")
        if (schemeEnd <= 0) return trimmed
        val scheme = baseUrl.substring(0, schemeEnd)
        val afterScheme = baseUrl.substring(schemeEnd + 3)
        val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (authorityEnd < 0) afterScheme else afterScheme.substring(0, authorityEnd)
        val origin = "$scheme://$authority"
        if (trimmed.startsWith("//")) return "$scheme:$trimmed"
        if (trimmed.startsWith("/")) return "$origin$trimmed"
        val basePath = baseUrl.substringBefore('?').substringBefore('#')
        val lastSlash = basePath.lastIndexOf('/')
        val dir = if (lastSlash >= schemeEnd + 3) basePath.substring(0, lastSlash + 1) else "$origin/"
        return "$dir$trimmed"
    }

    private data class Block(val lines: List<String>, val durationSec: Double)
    private data class KeptBlock(val lines: List<String>, val inheritedKey: String?, val inheritedMap: String?)
}

internal expect object HlsAdFilterProxy {
    suspend fun resolvePlaybackUrl(
        url: String,
        streamType: String?,
        requestHeaders: Map<String, String> = emptyMap(),
    ): String
    fun clear()
}
