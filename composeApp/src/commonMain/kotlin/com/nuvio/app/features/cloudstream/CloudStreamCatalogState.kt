package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Persist only descriptive metadata; no executable package, token, stream or credential. */
@Serializable
internal data class CatalogPluginRow(
    val id: String,
    val name: String,
    val internalName: String,
    val author: String,
    val language: String?,
    val status: String,
    val version: Int,
    val previousVersion: Int? = null,
    val iconUrl: String? = null,
    val description: String? = null,
    val hasSha256: Boolean = false,
)

@Serializable
internal data class CatalogRepoRow(
    val requestedUrl: String,
    val sourceUrl: String,
    val name: String,
    val description: String? = null,
    val iconUrl: String? = null,
    val lastCheckedAtMs: Long,
    val plugins: List<CatalogPluginRow>,
)

@Serializable
internal data class CatalogSavedState(
    val autoRefresh: Boolean = true,
    val repos: List<CatalogRepoRow> = emptyList(),
)

internal data class CatalogUiState(
    val saved: CatalogSavedState = CatalogSavedState(),
    val ready: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
)

/** Instance belongs to one immutable account/profile key. Serialization is injectable for tests. */
internal class CloudStreamCatalogManager(
    private val read: suspend () -> String?,
    private val write: suspend (String) -> Unit,
    private val fetch: suspend (String) -> CloudStreamCatalog,
    private val clock: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(CatalogUiState())
    val state: StateFlow<CatalogUiState> = _state.asStateFlow()

    suspend fun initialize() = mutex.withLock {
        if (_state.value.ready) return@withLock
        try {
            val saved = read()?.let { json.decodeFromString<CatalogSavedState>(it) } ?: CatalogSavedState()
            _state.value = CatalogUiState(saved = saved, ready = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Do not overwrite an unreadable persisted state with an empty catalog.
            _state.value = CatalogUiState(message = "Could not read saved CS3 catalog. Retry opening settings.")
        }
    }

    suspend fun add(url: String) = action {
        val requested = url.trim()
        require(requested.length in 1..2048) { "Invalid repository URL length" }
        val current = _state.value.saved
        val existing = current.repos.firstOrNull { it.requestedUrl == requested || it.sourceUrl == requested }
        require(existing != null || current.repos.size < MAX_REPOS) { "Repository limit reached" }
        val result = fetch(requested)
        val source = result.repository.sourceUrl
        val previous = existing ?: current.repos.firstOrNull { it.sourceUrl == source }
        val row = snapshot(requested, result, previous)
        save(current.copy(repos = replace(current.repos, previous, row)))
        _state.value = _state.value.copy(message = "Loaded ${row.plugins.size} plugin metadata entries.")
    }

    suspend fun refresh(sourceUrl: String) = action {
        val current = _state.value.saved
        val old = current.repos.firstOrNull { it.sourceUrl == sourceUrl } ?: return@action
        val row = snapshot(old.requestedUrl, fetch(old.requestedUrl), old)
        save(current.copy(repos = replace(current.repos, old, row)))
        _state.value = _state.value.copy(message = "Repository metadata refreshed.")
    }

    suspend fun refreshDue() = action {
        val initial = _state.value.saved
        if (!initial.autoRefresh) return@action
        val due = initial.repos.filter { clock() - it.lastCheckedAtMs >= REFRESH_INTERVAL_MS }
        var failed = 0
        var refreshed = 0
        for (old in due) {
            try {
                val row = snapshot(old.requestedUrl, fetch(old.requestedUrl), old)
                val current = _state.value.saved
                save(current.copy(repos = replace(current.repos, old, row)))
                refreshed++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed++
            }
        }
        if (failed > 0 || refreshed > 0) {
            _state.value = _state.value.copy(message = "Metadata refresh: $refreshed succeeded; $failed failed. Last saved data retained.")
        }
    }

    suspend fun remove(sourceUrl: String) = action {
        val current = _state.value.saved
        save(current.copy(repos = current.repos.filterNot { it.sourceUrl == sourceUrl }))
    }

    suspend fun setAutoRefresh(enabled: Boolean) = action {
        save(_state.value.saved.copy(autoRefresh = enabled))
    }

    private suspend fun action(block: suspend () -> Unit) = mutex.withLock {
        if (!_state.value.ready) return@withLock
        _state.value = _state.value.copy(busy = true, message = null)
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudStreamCatalogHttpException) {
            _state.value = _state.value.copy(message = "Repository returned HTTP ${e.status}. Last saved data retained.")
        } catch (_: Exception) {
            _state.value = _state.value.copy(message = "Could not update CS3 catalog. Check the repository URL and connection.")
        } finally {
            _state.value = _state.value.copy(busy = false)
        }
    }

    private suspend fun save(saved: CatalogSavedState) {
        val encoded = json.encodeToString(saved)
        require(encoded.length <= MAX_SAVED_CHARS) { "Catalog cache limit reached" }
        write(encoded)
        _state.value = _state.value.copy(saved = saved)
    }

    private fun snapshot(url: String, catalog: CloudStreamCatalog, previous: CatalogRepoRow?): CatalogRepoRow {
        require(catalog.plugins.size <= MAX_PLUGINS) { "Too many plugins in repository" }
        val prior = previous?.plugins.orEmpty().associateBy { it.internalName }
        val manifest = catalog.repository
        return CatalogRepoRow(
            requestedUrl = url,
            sourceUrl = manifest.sourceUrl,
            name = manifest.name.take(200),
            description = manifest.description?.take(400),
            iconUrl = safeIcon(manifest.iconUrl),
            lastCheckedAtMs = clock(),
            plugins = catalog.plugins.map { plugin ->
                val old = prior[plugin.internalName]
                CatalogPluginRow(
                    id = plugin.id.value,
                    name = plugin.name.take(150),
                    internalName = plugin.internalName,
                    author = plugin.authors.joinToString(", ").take(180),
                    language = plugin.language?.take(30),
                    status = plugin.status.name,
                    version = plugin.version,
                    previousVersion = old?.let { if (plugin.version != it.version) it.version else it.previousVersion },
                    iconUrl = safeIcon(plugin.iconUrl),
                    description = plugin.description?.take(300),
                    hasSha256 = plugin.fileHash != null,
                )
            },
        )
    }

    private fun replace(rows: List<CatalogRepoRow>, old: CatalogRepoRow?, new: CatalogRepoRow) =
        (rows.filterNot { it.sourceUrl == new.sourceUrl || it.sourceUrl == old?.sourceUrl } + new)
            .sortedBy { it.name.lowercase() }

    private fun safeIcon(url: String?) = url?.takeIf {
        it.startsWith("https://", ignoreCase = true) && it.length <= 2048 && it.none(Char::isWhitespace)
    }

    companion object {
        private const val MAX_REPOS = 20
        private const val MAX_PLUGINS = 2000
        private const val MAX_SAVED_CHARS = 4 * 1024 * 1024
        private const val REFRESH_INTERVAL_MS = 24 * 60 * 60 * 1000L
    }
}
