package com.nuvio.app.features.cloudstream

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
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

private fun parseEpisodeNumber(name: String, slug: String): Int? {
    val cleanName = name.trim()
    episodeNumberRegex.find(cleanName)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    plainNumberRegex.matchEntire(cleanName)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    val cleanSlug = slug.trim()
    Regex("""(?i)(?:tap|ep)-0*(\d{1,4})""").find(cleanSlug)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    return null
}

private fun normalizeEpisodeKey(name: String, slug: String, fallbackIndex: Int): String {
    val raw = slug.trim().ifBlank { name.trim() }.ifBlank { "ep-$fallbackIndex" }
    return raw.lowercase().replace(Regex("\\s+"), "-")
}

private fun safeHttpsUrlOrNull(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return runCatching {
        val uri = URI(value)
        if (uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
            value
        } else null
    }.getOrNull()
}

private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull
private fun JsonElement.objOrNull(): JsonObject? = this as? JsonObject
private fun JsonElement.arrOrEmpty(): JsonArray = (this as? JsonArray) ?: JsonArray(emptyList())

/**
 * Ported JVM source adapter for KKPhim (phimapi.com JSON API).
 * Note: KKPhim returns direct HTTPS m3u8 URLs in its detail JSON.
 */
internal class KkPhimPortSource(
    private val fetch: suspend (String) -> String = DesktopCs3ProviderHttp::getJson,
) : PortedMainApi() {
    override val providerId = "kkphim"
    override val historyAliases = setOf("KKPhim", "kkphim")

    private val detailCache = ConcurrentHashMap<String, JsonObject>()

    override suspend fun search(query: String): List<PortedSearch> {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
        val root = providerJson.parseToJsonElement(fetch("https://phimapi.com/v1/api/tim-kiem?keyword=$encoded&limit=24")).jsonObject
        val items = root["data"]?.objOrNull()?.get("items")?.arrOrEmpty() ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el.objOrNull() ?: return@mapNotNull null
            val slug = obj.str("slug") ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            PortedSearch(
                name = name,
                data = slug,
                type = mapType(obj.str("type")),
                year = obj.int("year"),
                posterUrl = normalizeImageUrl(obj.str("poster_url") ?: obj.str("thumb_url")),
            )
        }
    }

    override suspend fun load(data: String): PortedTitle? {
        val slug = data.trim().takeIf { it.isNotBlank() } ?: return null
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
                    val epName = epObj.str("name") ?: "Tập ${idx + 1}"
                    val epSlug = epObj.str("slug").orEmpty()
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
        )
    }

    override suspend fun loadLinks(
        data: String,
        subtitleCallback: (CloudStreamSubtitle) -> Unit,
        callback: (CloudStreamPlaybackSource) -> Unit,
    ): Boolean {
        val parts = data.split('\n', limit = 2)
        val slug = parts[0].trim().takeIf { it.isNotBlank() } ?: return false
        val targetEpKey = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        val root = fetchDetail(slug)
        val servers = root["episodes"]?.arrOrEmpty() ?: return false
        var emitted = false

        servers.forEach { serverEl ->
            val serverObj = serverEl.objOrNull() ?: return@forEach
            val serverName = serverObj.str("server_name") ?: "KKPhim"
            val serverData = serverObj["server_data"]?.arrOrEmpty() ?: return@forEach
            serverData.forEachIndexed { idx, epEl ->
                val epObj = epEl.objOrNull() ?: return@forEachIndexed
                val epName = epObj.str("name") ?: "Tập ${idx + 1}"
                val epSlug = epObj.str("slug").orEmpty()
                val epKey = normalizeEpisodeKey(epName, epSlug, idx + 1)
                if (targetEpKey == null || epKey == targetEpKey) {
                    val m3u8 = safeHttpsUrlOrNull(epObj.str("link_m3u8"))
                    if (m3u8 != null) {
                        callback(CloudStreamPlaybackSource(name = "$serverName · $epName", url = m3u8))
                        emitted = true
                    }
                }
            }
        }
        return emitted
    }

    private suspend fun fetchDetail(slug: String): JsonObject {
        detailCache[slug]?.let { return it }
        val root = providerJson.parseToJsonElement(fetch("https://phimapi.com/phim/$slug")).jsonObject
        if (detailCache.size >= 32) detailCache.clear()
        detailCache[slug] = root
        return root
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
internal class NguonCPortSource(
    private val fetch: suspend (String) -> String = DesktopCs3ProviderHttp::getJson,
) : PortedMainApi() {
    override val providerId = "nguonc"
    override val historyAliases = setOf("NguonC", "nguonc", "Nguồn C")

    private val detailCache = ConcurrentHashMap<String, JsonObject>()

    override suspend fun search(query: String): List<PortedSearch> {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
        val root = providerJson.parseToJsonElement(fetch("https://phim.nguonc.com/api/films/search?keyword=$encoded")).jsonObject
        val items = root["items"]?.arrOrEmpty() ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el.objOrNull() ?: return@mapNotNull null
            val slug = obj.str("slug") ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            val totalEps = obj.int("total_episodes") ?: 0
            val currentEp = obj.str("current_episode").orEmpty()
            val type = if (totalEps == 1 || currentEp.equals("FULL", ignoreCase = true)) {
                CloudStreamTvType.Movie
            } else {
                CloudStreamTvType.TvSeries
            }
            PortedSearch(
                name = name,
                data = slug,
                type = type,
                year = obj.int("year"),
                description = obj.str("description"),
                posterUrl = safeHttpsUrlOrNull(obj.str("poster_url") ?: obj.str("thumb_url")),
            )
        }
    }

    override suspend fun load(data: String): PortedTitle? {
        val slug = data.trim().takeIf { it.isNotBlank() } ?: return null
        val root = fetchDetail(slug)
        val movie = root["movie"]?.objOrNull() ?: return null
        val name = movie.str("name") ?: return null
        val type = resolveMovieType(movie)
        val servers = movie["episodes"]?.arrOrEmpty().orEmpty()

        val episodes = if (type.nuvioType == "movie") {
            emptyList()
        } else {
            val grouped = LinkedHashMap<String, CloudStreamEpisode>()
            servers.forEach { serverEl ->
                val serverObj = serverEl.objOrNull() ?: return@forEach
                val items = serverObj["items"]?.arrOrEmpty() ?: return@forEach
                items.forEachIndexed { idx, epEl ->
                    val epObj = epEl.objOrNull() ?: return@forEachIndexed
                    val epName = epObj.str("name") ?: "Tập ${idx + 1}"
                    val epSlug = epObj.str("slug").orEmpty()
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
            year = movie.int("year"),
            description = movie.str("description"),
            posterUrl = safeHttpsUrlOrNull(movie.str("poster_url") ?: movie.str("thumb_url")),
            episodes = episodes,
        )
    }

    override suspend fun loadLinks(
        data: String,
        subtitleCallback: (CloudStreamSubtitle) -> Unit,
        callback: (CloudStreamPlaybackSource) -> Unit,
    ): Boolean {
        val parts = data.split('\n', limit = 2)
        val slug = parts[0].trim().takeIf { it.isNotBlank() } ?: return false
        val targetEpKey = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        val root = fetchDetail(slug)
        val movie = root["movie"]?.objOrNull() ?: return false
        val servers = movie["episodes"]?.arrOrEmpty() ?: return false
        var emitted = false

        servers.forEach { serverEl ->
            val serverObj = serverEl.objOrNull() ?: return@forEach
            val serverName = serverObj.str("server_name") ?: "NguonC"
            val items = serverObj["items"]?.arrOrEmpty() ?: return@forEach
            items.forEachIndexed { idx, epEl ->
                val epObj = epEl.objOrNull() ?: return@forEachIndexed
                val epName = epObj.str("name") ?: "Tập ${idx + 1}"
                val epSlug = epObj.str("slug").orEmpty()
                val epKey = normalizeEpisodeKey(epName, epSlug, idx + 1)
                if (targetEpKey == null || epKey == targetEpKey) {
                    val m3u8 = safeHttpsUrlOrNull(epObj.str("m3u8"))
                    if (m3u8 != null) {
                        callback(CloudStreamPlaybackSource(name = "$serverName · $epName", url = m3u8))
                        emitted = true
                    }
                }
            }
        }
        return emitted
    }

    private suspend fun fetchDetail(slug: String): JsonObject {
        detailCache[slug]?.let { return it }
        val root = providerJson.parseToJsonElement(fetch("https://phim.nguonc.com/api/film/$slug")).jsonObject
        if (detailCache.size >= 32) detailCache.clear()
        detailCache[slug] = root
        return root
    }

    private fun resolveMovieType(movie: JsonObject): CloudStreamTvType {
        val formats = movie["category"]?.objOrNull()?.get("1")?.objOrNull()?.get("list")?.arrOrEmpty()
            ?.mapNotNull { it.objOrNull()?.str("name")?.lowercase() }.orEmpty()
        return when {
            formats.any { it.contains("phim lẻ") } -> CloudStreamTvType.Movie
            formats.any { it.contains("hoạt hình") } -> CloudStreamTvType.Anime
            formats.any { it.contains("phim bộ") } -> CloudStreamTvType.TvSeries
            (movie.int("total_episodes") ?: 0) == 1 -> CloudStreamTvType.Movie
            else -> CloudStreamTvType.TvSeries
        }
    }
}

internal object DesktopCs3KkPhimProvider : DesktopCs3Provider by DesktopCs3PortAdapter(KkPhimPortSource())
internal object DesktopCs3NguonCProvider : DesktopCs3Provider by DesktopCs3PortAdapter(NguonCPortSource())
