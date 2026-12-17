package com.nuvio.app.features.cloudstream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalScreenActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.prefs.Preferences

private val providerNames = linkedMapOf("kkphim" to "KKPhim", "nguonc" to "NguonC")
private object DesktopProviderPreferences {
    private fun prefs() = Preferences.userRoot().node("com/nuvio/enhanced/cs3-providers")
    fun enabled(id: String): Boolean = runCatching { prefs().getBoolean(id, true) }.getOrDefault(true)
    fun set(id: String, enabled: Boolean) { runCatching { prefs().putBoolean(id, enabled) } }
}

private fun providerName(id: String) = providerNames[id] ?: id

private fun playbackRequest(
    detail: CloudStreamLoadItem, episode: CloudStreamEpisode?, source: CloudStreamPlaybackSource,
    resumeMs: Long? = null,
): Cs3PortedPlaybackRequest {
    // Keep the existing 0.8.5 ported identity format for native local history.
    val id = if (episode == null) "cs3port:${detail.providerId}:${detail.data}"
        else "cs3port:${detail.providerId}:${detail.data}:${episode.season ?: 1}:${episode.episode ?: episode.name}"
    return Cs3PortedPlaybackRequest(
        providerId = detail.providerId, title = detail.name, contentType = detail.type.nuvioType,
        contentId = id, seasonNumber = episode?.season, episodeNumber = episode?.episode,
        episodeTitle = episode?.name, posterUrl = detail.posterUrl, source = source,
        initialPositionMs = resumeMs,
    )
}

@Composable
internal actual fun Cs3ProviderSearchSection(query: String) {
    val runtime = remember { desktopCs3FixtureRuntime() }
    val play = LocalCs3PortedPlayback.current
    val active = LocalScreenActive.current
    var enabled by remember { mutableStateOf(providerNames.keys.filter { DesktopProviderPreferences.enabled(it) }.toSet()) }
    var results by remember(query, enabled) { mutableStateOf(emptyList<CloudStreamSearchItem>()) }
    var status by remember(query, enabled) { mutableStateOf("") }
    var selected by remember { mutableStateOf<CloudStreamSearchItem?>(null) }
    LaunchedEffect(query, enabled, active) {
        if (!active || query.isBlank() || enabled.isEmpty()) return@LaunchedEffect
        status = "Searching CS3 providers…"
        delay(350)
        val response = enabled.map { id -> async { id to runtime.search(id, query) } }.awaitAll()
        results = response.flatMap { (_, result) ->
            when (result) {
                is DesktopCs3Result.Success -> result.value.take(12)
                is DesktopCs3Result.Failure -> emptyList()
            }
        }
        val failures = response.mapNotNull { (id, result) ->
            (result as? DesktopCs3Result.Failure)?.let { providerName(id) + ": " + it.message }
        }
        status = listOf("${results.size} results", failures.joinToString(" · ")).filter { it.isNotBlank() }.joinToString(" · ")
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("CS3 providers", style = MaterialTheme.typography.titleMedium)
        Row {
            providerNames.forEach { (id, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = id in enabled, onCheckedChange = { checked ->
                        DesktopProviderPreferences.set(id, checked)
                        enabled = if (checked) enabled + id else enabled - id
                    })
                    Text(label, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        if (enabled.isEmpty()) Text("Enable a provider to search.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        results.forEach { item ->
            TextButton(onClick = { selected = item }, modifier = Modifier.fillMaxWidth()) {
                Text(listOfNotNull(item.name, item.year?.toString(), providerName(item.providerId)).joinToString(" · "))
            }
        }
    }
    if (play != null) selected?.let { item ->
        ProviderTitleDialog(runtime, item, onDismiss = { selected = null }, onPlay = { request ->
            selected = null
            play(request)
        })
    }
}

@Composable
private fun ProviderTitleDialog(
    runtime: DesktopCs3Runtime, item: CloudStreamSearchItem,
    onDismiss: () -> Unit, onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) {
    var detail by remember(item) { mutableStateOf<CloudStreamLoadItem?>(null) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    LaunchedEffect(item) {
        when (val result = runtime.load(item)) {
            is DesktopCs3Result.Success -> detail = result.value
            is DesktopCs3Result.Failure -> error = result.message
        }
    }
    val loaded = detail
    if (loaded != null) ProviderResolveDialog(runtime, loaded, null, null, onDismiss, onPlay)
    else AlertDialog(
        onDismissRequest = onDismiss, title = { Text(item.name) },
        text = { if (error == null) CircularProgressIndicator() else Text(error.orEmpty()) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
internal actual fun Cs3HistoryPlaybackDialog(
    row: Cs3HistoryRow, startFromBeginning: Boolean, onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) {
    val runtime = remember { desktopCs3FixtureRuntime() }
    var matched by remember(row) { mutableStateOf<DesktopHistoryMatch?>(null) }
    LaunchedEffect(row) { matched = runtime.findHistoryCandidate(row) }
    when (val candidate = matched) {
        is DesktopHistoryMatch.Candidate -> {
            if (!DesktopProviderPreferences.enabled(candidate.detail.providerId)) {
                AlertDialog(onDismissRequest = onDismiss, title = { Text(row.title) },
                    text = { Text("This provider is disabled. Enable it in Search.") },
                    confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
            } else {
                ProviderResolveDialog(runtime, candidate.detail, candidate.episode,
                    if (startFromBeginning) 0L else candidate.positionMs,
                    onDismiss, onPlay)
            }
        }
        else -> AlertDialog(
            onDismissRequest = onDismiss, title = { Text(row.title) },
            text = {
                if (candidate == null) CircularProgressIndicator()
                else Text((candidate as DesktopHistoryMatch.Unavailable).reason +
                    " Your Android watch progress is preserved. Search manually if necessary.")
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
    }
}

@Composable
private fun ProviderResolveDialog(
    runtime: DesktopCs3Runtime,
    detail: CloudStreamLoadItem,
    matchedEpisode: CloudStreamEpisode?,
    historyPositionMs: Long?,
    onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember(detail) { mutableStateOf(false) }
    var message by remember(detail) { mutableStateOf("") }
    var resolvedEpisode by remember(detail) { mutableStateOf<CloudStreamEpisode?>(null) }
    var sources by remember(detail) { mutableStateOf(emptyList<CloudStreamPlaybackSource>()) }
    var resume by remember(detail, historyPositionMs) { mutableStateOf(historyPositionMs ?: 0L) }
    fun resolve(episode: CloudStreamEpisode?) {
        if (busy) return
        busy = true
        message = ""
        sources = emptyList()
        resolvedEpisode = episode
        scope.launch {
            try {
                when (val result = runtime.resolve(detail, episode)) {
                    is DesktopCs3Result.Success -> sources = result.value
                    is DesktopCs3Result.Failure -> message = result.message
                }
            } finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(detail.name) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    Text(listOfNotNull(providerName(detail.providerId), detail.year?.toString(),
                        detail.type.nuvioType).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (historyPositionMs != null) {
                    item {
                        Text("From Android history. Confirm the title and episode before playing.")
                        Text("Saved position: ${historyPositionMs / 60_000} min " +
                            "${(historyPositionMs / 1000) % 60} sec")
                        matchedEpisode?.let { Text(it.name) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = resume == 0L, onCheckedChange = { resume = if (it) 0L else historyPositionMs })
                            Text("Start from beginning")
                        }
                        TextButton(enabled = !busy, onClick = { resolve(matchedEpisode) }) {
                            Text("Confirm title & find source")
                        }
                    }
                } else if (detail.episodes.isEmpty()) {
                    item { TextButton(enabled = !busy, onClick = { resolve(null) }) { Text("Find playback source") } }
                } else {
                    items(detail.episodes) { episode ->
                        TextButton(enabled = !busy, onClick = { resolve(episode) }) { Text(episode.name) }
                    }
                }
                if (busy) item { CircularProgressIndicator() }
                if (message.isNotBlank()) item { Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(sources) { source ->
                    TextButton(enabled = !busy, onClick = {
                        onPlay(playbackRequest(detail, resolvedEpisode, source, historyPositionMs?.let { resume }))
                    }) { Text("Play · " + source.name) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
