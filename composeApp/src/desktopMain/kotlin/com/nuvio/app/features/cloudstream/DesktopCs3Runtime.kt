package com.nuvio.app.features.cloudstream

import java.net.URI
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Source-level adapter contract for trusted, compiled-in JVM providers.
 * This is not the Android CloudStream SDK or a sandbox for third-party code.
 * Provider payloads are opaque: do not use displayed episode numbers as IDs.
 */
internal interface DesktopCs3Provider {
    val id: String
    // Reviewed explicit aliases from Android history; never infer a provider from a title.
    val historyAliases: Set<String> get() = emptySet()
    suspend fun search(query: String): List<CloudStreamSearchItem>
    suspend fun load(data: String): CloudStreamLoadItem
    suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource>
}

internal sealed interface DesktopCs3Result<out T> {
    data class Success<T>(val value: T) : DesktopCs3Result<T>
    data class Failure(val message: String) : DesktopCs3Result<Nothing>
}

internal class DesktopCs3Runtime(
    providers: List<DesktopCs3Provider>,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMs: Long = 10_000,
    private val additionalProviders: () -> List<DesktopCs3Provider> = { emptyList() },
) {
    private val registry = providers.associateBy { it.id }
    private val permits = Semaphore(2)
    private val searchCache = DesktopCs3SearchCache()

    init {
        require(registry.size == providers.size && registry.keys.none { it.isBlank() })
        require(timeoutMs > 0)
    }

    internal fun historyProviderIds(label: String): List<String> {
        val normalized = historyLabel(label)
        val builtIn = registry.values.filter { provider ->
            provider.historyAliases.any { historyLabel(it) == normalized }
        }.map { it.id }
        return builtIn.ifEmpty { additionalProviders().filter { p -> p.historyAliases.any { historyLabel(it) == normalized } }.map { it.id } }
    }

    suspend fun search(providerId: String, query: String, refresh: Boolean = false): DesktopCs3Result<List<CloudStreamSearchItem>> {
        val term = query.trim()
        if (term.isEmpty() || term.length > 200) return DesktopCs3Result.Failure("Invalid search query.")
        val key = providerId to term
        if (refresh) searchCache.invalidate(key)
        else if (!providerId.startsWith("sky-")) searchCache.get(key)?.let { return DesktopCs3Result.Success(it) }
        val result = run(providerId) { provider ->
            provider.search(term).take(100).also { items ->
                require(items.all { it.providerId == provider.id && it.data.isNotBlank() })
            }
        }
        if (result is DesktopCs3Result.Success && result.value.isNotEmpty() && !providerId.startsWith("sky-")) searchCache.put(key, result.value)
        return result
    }

    /** Concurrent, bounded catalog search. One provider failure does not discard other results. */
    suspend fun searchAll(query: String): Map<String, DesktopCs3Result<List<CloudStreamSearchItem>>> =
        coroutineScope {
            registry.keys.map { id -> async { id to search(id, query) } }.awaitAll().toMap()
        }

    suspend fun load(item: CloudStreamSearchItem): DesktopCs3Result<CloudStreamLoadItem> =
        run(item.providerId) { provider ->
            require(item.data.isNotBlank())
            provider.load(item.data).also { detail ->
                require(detail.providerId == provider.id && detail.data.isNotBlank())
                require(detail.episodes.size <= 5_000 && detail.episodes.all { it.data.isNotBlank() })
            }.normalizedEpisodeMetadata()
        }

    suspend fun resolve(
        detail: CloudStreamLoadItem,
        episode: CloudStreamEpisode? = null,
    ): DesktopCs3Result<List<CloudStreamPlaybackSource>> = run(detail.providerId) { provider ->
        val payload = if (detail.episodes.isNotEmpty()) {
            require(episode != null && episode in detail.episodes)
            episode.data
        } else {
            require(episode == null)
            require(detail.type.nuvioType == "movie")
            detail.data
        }
        require(payload.isNotBlank())
        provider.loadLinks(payload).take(100).filter { source ->
            safeHttps(source.url) && source.subtitles.all { safeHttps(it.url) }
        }.also { if (it.isEmpty()) throw NoDirectCs3Source() }
    }

    private suspend fun <T> run(
        providerId: String,
        operation: suspend (DesktopCs3Provider) -> T,
    ): DesktopCs3Result<T> {
        val provider = (registry[providerId] ?: additionalProviders().firstOrNull { it.id == providerId }) ?: return DesktopCs3Result.Failure("Provider is not registered.")
        return try {
            withTimeoutOrNull(if (providerId.startsWith("sky-")) 120_000L else timeoutMs) {
                permits.withPermit {
                    withContext(dispatcher) { DesktopCs3Result.Success(operation(provider)) }
                }
            } ?: DesktopCs3Result.Failure("Provider timed out.")
        } catch (unavailable: NguonCSourceUnavailable) {
            DesktopCs3Result.Failure(unavailable.issue.message)
        } catch (_: NoDirectCs3Source) {
            DesktopCs3Result.Failure("No supported direct HTTPS playback source for this episode. Embed-only sources are not supported.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Do not include internal payloads, URLs or credentials in UI error messages.
            DesktopCs3Result.Failure("Provider returned invalid data or could not complete the request.")
        }
    }

    private fun safeHttps(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null
    }.getOrDefault(false)
}

/** Entirely synthetic offline fixture; the reserved .invalid domain is never fetched. */
internal object DesktopCs3FixtureProvider : DesktopCs3Provider {
    override val id = "builtin-fixture"
    private const val title = "Desktop Runtime Demo"
    private const val seriesData = "fixture:series"
    // Deliberately unsorted and opaque: tests catch accidental index-based link resolution.
    private val episodes = listOf(
        CloudStreamEpisode("fixture:green", "Episode 3", 1, 3),
        CloudStreamEpisode("fixture:blue", "Episode 1", 1, 1),
        CloudStreamEpisode("fixture:red", "Episode 2", 1, 2),
    )

    override suspend fun search(query: String) =
        if (title.contains(query, ignoreCase = true)) {
            listOf(CloudStreamSearchItem(id, seriesData, title, CloudStreamTvType.TvSeries))
        } else emptyList()

    override suspend fun load(data: String): CloudStreamLoadItem {
        require(data == seriesData)
        return CloudStreamLoadItem(
            id, data, title, CloudStreamTvType.TvSeries,
            description = "Offline synthetic diagnostic data. No external provider or media.",
            episodes = episodes,
        )
    }

    override suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource> {
        val episode = episodes.single { it.data == data }
        return listOf(CloudStreamPlaybackSource(
            name = "Fixture episode ${episode.episode}",
            url = "https://media.example.invalid/${data.substringAfter(':')}.mp4",
            quality = 720,
        ))
    }
}

internal fun desktopCs3FixtureRuntime() = DesktopCs3Runtime(
    listOf(
        DesktopCs3FixtureProvider,
        DesktopCs3OpenMediaProvider,
        DesktopCs3KkPhimProvider,
        DesktopCs3NguonCProvider,
    )
)

// Bounded process-only catalog cache; never retains resolved media or credentials.
internal class DesktopCs3SearchCache(
    private val maxEntries: Int = 48,
    private val ttlNanos: Long = 30_000_000_000L,
    private val clock: () -> Long = System::nanoTime,
) {
    private data class Entry(val items: List<CloudStreamSearchItem>, val inserted: Long)
    private val mutex = Mutex()
    private val entries = LinkedHashMap<Pair<String, String>, Entry>(16, 0.75f, true)
    init { require(maxEntries > 0 && ttlNanos > 0) }
    suspend fun get(key: Pair<String, String>): List<CloudStreamSearchItem>? = mutex.withLock {
        val entry = entries[key] ?: return@withLock null
        if (clock() - entry.inserted >= ttlNanos) {
            entries.remove(key)
            null
        } else entry.items
    }
    suspend fun invalidate(key: Pair<String, String>) = mutex.withLock { entries.remove(key); Unit }
    suspend fun put(key: Pair<String, String>, items: List<CloudStreamSearchItem>) = mutex.withLock {
        entries[key] = Entry(items.toList(), clock())
        while (entries.size > maxEntries) entries.remove(entries.keys.first())
    }
}

internal val sharedDesktopCs3Runtime by lazy {
    DesktopCs3Runtime(listOf(DesktopCs3FixtureProvider, DesktopCs3OpenMediaProvider, DesktopCs3KkPhimProvider, DesktopCs3NguonCProvider),
        additionalProviders = SkyCs3Registry::available)
}

private class NoDirectCs3Source : Exception()
