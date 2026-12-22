package com.nuvio.app.features.cloudstream

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object DesktopCs3ProviderHttp {
    private const val maxBytes = 4 * 1024 * 1024
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    suspend fun getJson(url: String): String = withContext(Dispatchers.IO) {
        val uri = URI.create(url)
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null) {
            "Provider URL must use HTTPS without embedded credentials"
        }
        val response = client.send(
            HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json, */*")
                .header("User-Agent", "Nuvio-Desktop/0.8")
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        response.body().use { stream ->
            if (response.statusCode() !in 200..299) {
                throw IllegalStateException("HTTP ${response.statusCode()}")
            }
            require(response.uri().scheme.equals("https", ignoreCase = true)) { "Insecure redirect" }
            val bytes = stream.readNBytes(maxBytes + 1)
            require(bytes.size <= maxBytes) { "Provider response exceeds 4 MiB" }
            bytes.toString(StandardCharsets.UTF_8)
        }
    }
}

private val providerJson = Json { ignoreUnknownKeys = true; isLenient = true }
private val episodeNumberRegex = Regex("""(?i)(?:tập|tap|episode|ep\.?)\s*0*(\d{1,4})""")
private val plainNumberRegex = Regex("""^0*(\d{1,4})$""")
private val slugEpisodeRegex = Regex("""(?i)(?:tap|ep)-0*(\d{1,4})""")
private val whitespaceDashRegex = Regex("\\s+")
private val validSlugRegex = Regex("[A-Za-z0-9_-]{1,300}")
private val tmdbNumericIdRegex = Regex("[1-9][0-9]{0,11}")
private val yearFourDigitsRegex = Regex("\\d{4}")

private fun parseEpisodeNumber(name: String, slug: String): Int? {
    val cleanName = name.trim()
    episodeNumberRegex.find(cleanName)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    plainNumberRegex.matchEntire(cleanName)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    val cleanSlug = slug.trim()
    slugEpisodeRegex.find(cleanSlug)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    return null
}

private fun normalizeEpisodeKey(name: String, slug: String, fallbackIndex: Int): String {
    val raw = slug.trim().ifBlank { name.trim() }.ifBlank { "ep-$fallbackIndex" }
    return raw.lowercase().replace(whitespaceDashRegex, "-")
}

private fun validProviderSlug(value: String): Boolean = value.matches(validSlugRegex)

private fun safeHttpsUrlOrNull(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return runCatching {
        val uri = URI(value)
        if (uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
            value
        } else null
    }.getOrNull()
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonElement.objOrNull(): JsonObject? = this as? JsonObject
private fun JsonElement.arrOrEmpty(): JsonArray = (this as? JsonArray) ?: JsonArray(emptyList())

private fun parseTmdbCanonicalId(movie: JsonObject, fallbackType: CloudStreamTvType): String? {
    val tmdb = movie["tmdb"] as? JsonObject ?: return null
    val rawId = (tmdb["id"] as? JsonPrimitive)?.let { p ->
        p.intOrNull?.takeIf { it > 0 }?.toString()
            ?: p.contentOrNull?.trim()?.takeIf { it.matches(tmdbNumericIdRegex) }
    } ?: return null
    val rawType = (tmdb["type"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
    val mediaType = when (rawType) {
        "movie" -> "movie"
        "tv", "series" -> "tv"
        else -> if (fallbackType.nuvioType == "movie") "movie" else "tv"
    }
    return "$mediaType:$rawId"
}

/**
 * Ported JVM source adapter for KKPhim (phimapi.com JSON API).
 * Note: KKPhim returns direct HTTPS m3u8 URLs in its detail JSON.
 */
internal class KkPhimPortSource(
    private val fetch: suspend (String) -> String = DesktopCs3ProviderHttp::getJson,
) : PortedMainApi() {
    override val providerId = "kkphim"
    override val historyAliases = setOf("KKPhim", "kkphim")

    override suspend fun search(query: String): List<PortedSearch> {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
        val root = providerJson.parseToJsonElement(fetch("https://phimapi.com/v1/api/tim-kiem?keyword=$encoded&limit=24")).jsonObject
        val items = root["data"]?.objOrNull()?.get("items")?.arrOrEmpty() ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el.objOrNull() ?: return@mapNotNull null
            val slug = obj.str("slug")?.takeIf(::validProviderSlug) ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            PortedSearch(
                name = name,
                data = slug,
                type = mapType(obj.str("type")),
                year = obj.int("year"),
                posterUrl = normalizeImageUrl(obj.str("poster_url") ?: obj.str("thumb_url")),
                originalName = obj.str("origin_name"),
            )
        }
    }

    override suspend fun load(data: String): PortedTitle? {
        val slug = data.trim().takeIf(::validProviderSlug) ?: return null
        val root = fetchDetail(slug)
        val movie = root["movie"]?.objOrNull() ?: return null
        val name = movie.str("name") ?: return null
        val type = mapType(movie.str("type"))
        val seasonHint = movie["tmdb"]?.objOrNull()?.int("season")?.takeIf { it > 0 } ?: 1
        val servers = root["episodes"]?.arrOrEmpty().orEmpty()

        val episodes = if (type.nuvioType == "movie") {
            emptyList()
        } else {
            val grouped = LinkedHashMap<String, CloudStreamEpisode>()
            servers.forEach { serverEl ->
                val serverObj = serverEl.objOrNull() ?: return@forEach
                val serverData = serverObj["server_data"]?.arrOrEmpty() ?: return@forEach
                serverData.forEachIndexed { idx, epEl ->
                    val epObj = epEl.objOrNull() ?: return@forEachIndexed
                    val epSlug = epObj.str("slug").orEmpty()
                    val epName = epObj.str("name") ?: epSlug.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                    val epKey = normalizeEpisodeKey(epName, epSlug, idx + 1)
                    if (!grouped.containsKey(epKey)) {
                        val number = parseEpisodeNumber(epName, epSlug)
                        grouped[epKey] = CloudStreamEpisode(
                            data = "$slug\n$epKey",
                            name = epName,
                            season = seasonHint,
                            episode = number,
                        )
                    }
                }
            }
            grouped.values.toList()
        }

        return PortedTitle(
            name = name,
            data = slug,
            type = type,
            year = movie.int("year"),
            description = movie.str("content"),
            posterUrl = normalizeImageUrl(movie.str("poster_url") ?: movie.str("thumb_url")),
            episodes = episodes,
            originalName = movie.str("origin_name"),
            tmdbId = parseTmdbCanonicalId(movie, type),
        )
    }

    override suspend fun loadLinks(
        data: String,
        subtitleCallback: (CloudStreamSubtitle) -> Unit,
        callback: (CloudStreamPlaybackSource) -> Unit,
    ): Boolean {
        val parts = data.split('\n', limit = 2)
        val slug = parts[0].trim().takeIf(::validProviderSlug) ?: return false
        val targetEpKey = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        val root = fetchDetail(slug)
        val movie = root["movie"] as? JsonObject ?: return false
        if (targetEpKey == null && mapType(movie.str("type")).nuvioType != "movie") return false
        val servers = root["episodes"] as? JsonArray ?: return false
        val emittedUrls = mutableSetOf<String>()

        for (serverEl in servers) {
            val server = serverEl as? JsonObject ?: continue
            val serverName = server.str("server_name") ?: "KKPhim"
            val items = server["server_data"] as? JsonArray ?: continue
            val candidates = items.mapIndexedNotNull { idx, element ->
                val ep = element as? JsonObject ?: return@mapIndexedNotNull null
                val epSlug = ep.str("slug").orEmpty()
                val epName = ep.str("name") ?: epSlug.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                val key = normalizeEpisodeKey(epName, epSlug, idx + 1)
                if (targetEpKey == null || key == targetEpKey) epName to ep else null
            }
            // Never guess when the API publishes multiple copies of the same identity
            // inside one server. Independent server variants remain available.
            val (epName, ep) = candidates.singleOrNull() ?: continue
            val m3u8 = safeHttpsUrlOrNull(ep.str("link_m3u8")) ?: continue
            if (emittedUrls.add(m3u8)) {
                callback(CloudStreamPlaybackSource(name = "$serverName · $epName", url = m3u8, isHls = true))
            }
        }
        return emittedUrls.isNotEmpty()
    }

    private suspend fun fetchDetail(slug: String): JsonObject {
        // Stream URLs may expire or rotate. Re-read the current API detail before
        // resolving playback instead of retaining an unbounded-lifetime link cache.
        require(validProviderSlug(slug))
        return providerJson.parseToJsonElement(fetch("https://phimapi.com/phim/$slug")).jsonObject
    }

    private fun mapType(raw: String?): CloudStreamTvType = when (raw?.trim()?.lowercase()) {
        "single" -> CloudStreamTvType.Movie
        "hoathinh" -> CloudStreamTvType.Anime
        "series", "tvshows" -> CloudStreamTvType.TvSeries
        else -> CloudStreamTvType.TvSeries
    }

    private fun normalizeImageUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val full = if (value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) {
            value
        } else {
            "https://phimimg.com/${value.trimStart('/')}"
        }
        return safeHttpsUrlOrNull(full)
    }
}

/**
 * Ported JVM source adapter for NguonC (phim.nguonc.com JSON API).
 * Note: Only direct HTTPS m3u8 URLs are emitted; Cloudflare-gated embed pages are not bypassed.
 */
// Explicit messages contain only fixed labels, never provider URLs or payload values.
internal enum class NguonCSourceIssue(val message: String) {
    InvalidCatalog("NguonC returned an invalid episode catalog."),
    EpisodeMissing("NguonC: saved episode not found in the current catalog."),
    AmbiguousEpisode("NguonC: duplicate episode identities; choose another source."),
    InvalidDirect("NguonC: the episode has an invalid or unsupported direct source."),
    EmbedOnly("NguonC: Embed-only source; direct HTTPS playback unavailable."),
    NoDirect("NguonC: the episode has no direct HTTPS playback source."),
}
internal data class DesktopCs3EmbedChoice(val name: String, val url: String) {
    override fun toString(): String = "DesktopCs3EmbedChoice(url=redacted)"
}

// Only the exact public player URL shape supplied by the NguonC catalog.
// No arbitrary websites, alternate schemes, userinfo, fragments or extra parameters.
private val streamCEmbedPattern = Regex("""https://embed[0-9]{1,3}\.streamc\.xyz/embed\.php\?hash=[a-fA-F0-9]{32}""")
internal fun isAllowedStreamCEmbed(url: String): Boolean = streamCEmbedPattern.matches(url)

internal class NguonCSourceUnavailable(
    val issue: NguonCSourceIssue,
    val embedChoices: List<DesktopCs3EmbedChoice> = emptyList(),
) : Exception()
private fun JsonObject.ncString(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }

// NguonC API server records have two observed catalog shapes. Prefer the
// non-empty canonical list; do not concatenate aliases and duplicate episodes.
private fun JsonObject.ncEpisodeItems(): JsonArray? {
    val primary = this["items"] as? JsonArray
    return primary?.takeIf { it.isNotEmpty() } ?: (this["server_data"] as? JsonArray) ?: primary
}

// Only construct a public title page on the provider's fixed HTTPS origin.
// Never launch an arbitrary embed URL or place stream tokens in the browser.
internal fun nguonCOfficialTitlePage(providerId: String, slug: String): String? =
    if (providerId == "nguonc" && validProviderSlug(slug)) "https://phim.nguonc.com/phim/$slug" else null

internal class NguonCPortSource(
    private val fetch: suspend (String) -> String = DesktopCs3ProviderHttp::getJson,
) : PortedMainApi() {
    override val providerId = "nguonc"
    override val historyAliases = setOf("NguonC", "nguonc", "Nguồn C")

    override suspend fun search(query: String): List<PortedSearch> {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
        val root = providerJson.parseToJsonElement(fetch("https://phim.nguonc.com/api/films/search?keyword=$encoded")).jsonObject
        val items = root["items"]?.arrOrEmpty() ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el.objOrNull() ?: return@mapNotNull null
            val slug = obj.ncString("slug")?.takeIf { validSlug(it) } ?: return@mapNotNull null
            val name = obj.ncString("name") ?: return@mapNotNull null
            val type = resolveMovieType(obj)
            PortedSearch(
                name = name,
                data = slug,
                type = type,
                year = resolveYear(obj),
                description = obj.ncString("description"),
                posterUrl = safeHttpsUrlOrNull(obj.ncString("poster_url")) ?: safeHttpsUrlOrNull(obj.ncString("thumb_url")),
                originalName = obj.ncString("original_name"),
            )
        }
    }

    override suspend fun load(data: String): PortedTitle? {
        val slug = data.trim().takeIf(::validSlug) ?: return null
        val root = fetchDetail(slug)
        val movie = root["movie"]?.objOrNull() ?: return null
        val name = movie.ncString("name") ?: return null
        val type = resolveMovieType(movie)
        val servers = movie["episodes"]?.arrOrEmpty().orEmpty()

        val episodes = if (type.nuvioType == "movie") {
            emptyList()
        } else {
            val grouped = LinkedHashMap<String, CloudStreamEpisode>()
            servers.forEach { serverEl ->
                val serverObj = serverEl.objOrNull() ?: return@forEach
                val items = serverObj.ncEpisodeItems() ?: return@forEach
                items.forEachIndexed { idx, epEl ->
                    val epObj = epEl.objOrNull() ?: return@forEachIndexed
                    val epSlug = epObj.ncString("slug").orEmpty()
                    val epName = epObj.ncString("name") ?: epSlug.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                    val epKey = normalizeEpisodeKey(epName, epSlug, idx + 1)
                    if (!grouped.containsKey(epKey)) {
                        val number = parseEpisodeNumber(epName, epSlug)
                        grouped[epKey] = CloudStreamEpisode(
                            data = "$slug\n$epKey",
                            name = epName,
                            season = 1,
                            episode = number,
                        )
                    }
                }
            }
            grouped.values.toList()
        }

        return PortedTitle(
            name = name,
            data = slug,
            type = type,
            year = resolveYear(movie),
            description = movie.ncString("description"),
            posterUrl = safeHttpsUrlOrNull(movie.ncString("poster_url")) ?: safeHttpsUrlOrNull(movie.ncString("thumb_url")),
            episodes = episodes,
            originalName = movie.ncString("original_name"),
            tmdbId = parseTmdbCanonicalId(movie, type),
        )
    }

    override suspend fun loadLinks(
        data: String,
        subtitleCallback: (CloudStreamSubtitle) -> Unit,
        callback: (CloudStreamPlaybackSource) -> Unit,
    ): Boolean {
        val parts = data.split('\n', limit = 2)
        val slug = parts[0].trim().takeIf(::validSlug) ?: return false
        val targetEpKey = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        val movie = fetchDetail(slug)["movie"] as? JsonObject
            ?: throw NguonCSourceUnavailable(NguonCSourceIssue.InvalidCatalog)
        val servers = movie["episodes"] as? JsonArray
            ?: throw NguonCSourceUnavailable(NguonCSourceIssue.InvalidCatalog)
        // A title-only request must never select arbitrary episodes of a series.
        if (targetEpKey == null && resolveMovieType(movie).nuvioType != "movie") {
            throw NguonCSourceUnavailable(NguonCSourceIssue.EpisodeMissing)
        }
        var matched = 0
        var ambiguous = false
        var hasEmbed = false
        var invalidDirect = false
        val embeds = linkedMapOf<String, DesktopCs3EmbedChoice>()
        val emittedUrls = mutableSetOf<String>()
        for (serverEl in servers) {
            val server = serverEl as? JsonObject ?: continue
            val items = server.ncEpisodeItems() ?: continue
            val candidates = items.mapIndexedNotNull { idx, element ->
                val ep = element as? JsonObject ?: return@mapIndexedNotNull null
                val epSlug = ep.ncString("slug").orEmpty()
                val epName = ep.ncString("name") ?: epSlug.takeIf { it.isNotBlank() }
                    ?: return@mapIndexedNotNull null
                val key = normalizeEpisodeKey(epName, epSlug, idx + 1)
                if (targetEpKey == null || key == targetEpKey) epName to ep else null
            }
            // Duplicate identities within one server cannot be reliably distinguished.
            if (candidates.size > 1) { ambiguous = true; continue }
            val (epName, ep) = candidates.singleOrNull() ?: continue
            matched++
            for (field in listOf("embed", "link_embed")) {
                val embed = ep.ncString(field) ?: continue
                hasEmbed = true
                if (isAllowedStreamCEmbed(embed) && embeds.size < 20) {
                    val serverName = server.ncString("server_name") ?: "NguonC"
                    embeds.putIfAbsent(embed, DesktopCs3EmbedChoice("$serverName · $epName", embed))
                }
            }
            // Accept explicit direct HLS fields only. The separate embedded
            // player is offered only when no direct URL is available.
            for (field in listOf("m3u8", "link_m3u8")) {
                val raw = ep.ncString(field)
                val direct = safeHttpsUrlOrNull(raw)
                val value = ep[field]
                invalidDirect = invalidDirect || (raw != null && direct == null) ||
                    (value != null && value != kotlinx.serialization.json.JsonNull &&
                        (value !is JsonPrimitive || !value.isString))
                if (direct != null && emittedUrls.add(direct)) {
                    val serverName = server.ncString("server_name") ?: "NguonC"
                    callback(CloudStreamPlaybackSource(name = "$serverName · $epName", url = direct, isHls = true))
                }
            }
        }
        if (emittedUrls.isNotEmpty()) return true
        val issue = when {
            ambiguous -> NguonCSourceIssue.AmbiguousEpisode
            matched == 0 -> NguonCSourceIssue.EpisodeMissing
            invalidDirect -> NguonCSourceIssue.InvalidDirect
            hasEmbed -> NguonCSourceIssue.EmbedOnly
            else -> NguonCSourceIssue.NoDirect
        }
        throw NguonCSourceUnavailable(issue,
            if (issue == NguonCSourceIssue.EmbedOnly) embeds.values.toList() else emptyList())
    }

    private suspend fun fetchDetail(slug: String): JsonObject {
        // Re-read current API detail on every resolve; never reuse cached media links.
        return providerJson.parseToJsonElement(fetch("https://phim.nguonc.com/api/film/$slug")).jsonObject
    }

    private fun validSlug(value: String): Boolean = value.matches(validSlugRegex)

    // CS3's DTO has category lists and totalEpisodes, but no guaranteed top-level year.
    private fun categoryNames(movie: JsonObject): List<String> =
        (movie["category"] as? JsonObject)?.values.orEmpty().flatMap { group ->
            ((group as? JsonObject)?.get("list") as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.ncString("name") }
        }

    private fun resolveYear(movie: JsonObject): Int? {
        fun plausible(year: Int?) = year?.takeIf { it in 1888..2100 }
        plausible((movie["year"] as? JsonPrimitive)?.intOrNull)?.let { return it }
        return categoryNames(movie).mapNotNull { label ->
            label.takeIf { it.matches(yearFourDigitsRegex) }?.toIntOrNull()?.let(::plausible)
        }.distinct().singleOrNull()
    }

    private fun resolveMovieType(movie: JsonObject): CloudStreamTvType {
        val formats = categoryNames(movie).map { it.lowercase() }
        val total = (movie["total_episodes"] as? JsonPrimitive)?.intOrNull ?: 0
        return when {
            formats.any { it == "phim bộ" } || total > 1 -> CloudStreamTvType.TvSeries
            formats.any { it == "phim lẻ" } -> CloudStreamTvType.Movie
            formats.any { it == "hoạt hình" } -> CloudStreamTvType.Anime
            total == 1 -> CloudStreamTvType.Movie
            else -> CloudStreamTvType.TvSeries
        }
    }

}

internal object DesktopCs3KkPhimProvider : DesktopCs3Provider by DesktopCs3PortAdapter(KkPhimPortSource())
internal object DesktopCs3NguonCProvider : DesktopCs3Provider by DesktopCs3PortAdapter(NguonCPortSource())
