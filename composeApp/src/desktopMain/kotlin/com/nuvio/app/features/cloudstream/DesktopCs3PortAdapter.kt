package com.nuvio.app.features.cloudstream

/**
 * Small, source-level JVM compatibility layer for reviewed, compiled-in providers.
 * Similar search/load/loadLinks shape to CloudStream MainAPI, NOT binary/SDK compatibility.
 * Android APIs, WebView, extractor registry and arbitrary downloaded code are deliberately absent.
 */
internal abstract class PortedMainApi {
    abstract val providerId: String
    open val historyAliases: Set<String> get() = emptySet()
    abstract suspend fun search(query: String): List<PortedSearch>
    abstract suspend fun load(data: String): PortedTitle?
    abstract suspend fun loadLinks(
        data: String,
        subtitleCallback: (CloudStreamSubtitle) -> Unit,
        callback: (CloudStreamPlaybackSource) -> Unit,
    ): Boolean
}

internal data class PortedSearch(
    val name: String,
    val data: String,
    val type: CloudStreamTvType,
    val year: Int? = null,
    val description: String? = null,
    val posterUrl: String? = null,
    val originalName: String? = null,
)

internal data class PortedTitle(
    val name: String,
    val data: String,
    val type: CloudStreamTvType,
    val year: Int? = null,
    val description: String? = null,
    val posterUrl: String? = null,
    val episodes: List<CloudStreamEpisode> = emptyList(),
    val originalName: String? = null,
    val tmdbId: String? = null,
)

/**
 * Host-side mapping. Provider IDs are assigned by the registry, not by upstream payload.
 * Source data stays opaque. In particular episode position/label is never used for resolving links.
 * The existing runtime remains responsible for timeouts, HTTPS descriptor validation and dispatch.
 */
internal class DesktopCs3PortAdapter(private val api: PortedMainApi) : DesktopCs3Provider {
    override val id: String = api.providerId.also {
        require(it.matches(Regex("[a-z0-9][a-z0-9._-]{0,79}")))
    }

    override val historyAliases: Set<String> = api.historyAliases.toSet()

    override suspend fun search(query: String): List<CloudStreamSearchItem> =
        api.search(query).take(100).map { row ->
            require(row.data.isNotBlank() && row.name.isNotBlank())
            CloudStreamSearchItem(
                providerId = id, data = row.data, name = row.name, type = row.type,
                year = row.year, description = row.description, posterUrl = row.posterUrl,
                originalName = row.originalName,
            )
        }

    override suspend fun load(data: String): CloudStreamLoadItem {
        val title = requireNotNull(api.load(data))
        require(title.name.isNotBlank() && title.data.isNotBlank())
        require(title.episodes.size <= 5_000)
        // Duplicate playback payloads for distinct rows are ambiguous; fail instead of playing a wrong episode.
        require(title.episodes.all { it.data.isNotBlank() } &&
            title.episodes.map { it.data }.distinct().size == title.episodes.size)
        return CloudStreamLoadItem(
            providerId = id, data = title.data, name = title.name, type = title.type,
            year = title.year, description = title.description, posterUrl = title.posterUrl,
            episodes = title.episodes, originalName = title.originalName, tmdbId = title.tmdbId,
        )
    }

    override suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource> {
        require(data.isNotBlank())
        val lock = Any()
        val links = mutableListOf<CloudStreamPlaybackSource>()
        val subtitles = mutableListOf<CloudStreamSubtitle>()
        val found = api.loadLinks(
            data,
            subtitleCallback = { subtitle ->
                synchronized(lock) { if (subtitles.size < 100) subtitles.add(subtitle) }
            },
            callback = { link ->
                synchronized(lock) { if (links.size < 100) links.add(link) }
            },
        )
        if (!found) return emptyList()
        return synchronized(lock) {
            links.map { link ->
                link.copy(subtitles = (link.subtitles + subtitles).distinct().take(100))
            }.distinct()
        }
    }
}
