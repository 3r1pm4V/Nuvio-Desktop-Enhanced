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
                val rewritten = if (trimmed.startsWith("#EXT-X-MEDIA:") && trimmed.contains("URI=\"")) {
                    uriAttrRegex.replace(line) { match ->
                        val abs = resolveUrl(baseUrl, match.groupValues[1])
                        "URI=\"${registerVariant(abs)}\""
                    }
                } else {
                    line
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
     * Returns a filtered media playlist with short mid-roll/pre-roll #EXT-X-DISCONTINUITY
     * ad blocks removed and all remaining URLs resolved to absolute URLs, or null if
     * no ad blocks were detected.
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

        val kept = mutableListOf<Block>()
        var removedCount = 0
        blocks.forEachIndexed { index, block ->
            val isAd = block.durationSec in 0.1..MAX_AD_BLOCK_SECONDS &&
                (index > 0 || block.durationSec <= MAX_PREROLL_AD_SECONDS)
            if (isAd) {
                removedCount++
            } else {
                kept += block
            }
        }
        if (removedCount == 0 || kept.isEmpty()) return null

        val out = StringBuilder(content.length)
        header.forEach { out.append(it).append('\n') }
        kept.forEachIndexed { idx, block ->
            if (idx > 0) out.append("#EXT-X-DISCONTINUITY\n")
            block.lines.forEach { raw ->
                val trimmed = raw.trim()
                val resolvedLine = when {
                    trimmed.isEmpty() -> raw
                    trimmed.startsWith("#") -> {
                        if ((trimmed.startsWith("#EXT-X-KEY:") || trimmed.startsWith("#EXT-X-MAP:")) &&
                            trimmed.contains("URI=\"")
                        ) {
                            uriAttrRegex.replace(raw) { match ->
                                "URI=\"${resolveUrl(baseUrl, match.groupValues[1])}\""
                            }
                        } else {
                            raw
                        }
                    }
                    else -> resolveUrl(baseUrl, trimmed)
                }
                out.append(resolvedLine).append('\n')
            }
        }
        footer.forEach { out.append(it).append('\n') }
        return out.toString()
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
}

internal expect object HlsAdFilterProxy {
    suspend fun resolvePlaybackUrl(
        url: String,
        streamType: String?,
        requestHeaders: Map<String, String> = emptyMap(),
    ): String
}
