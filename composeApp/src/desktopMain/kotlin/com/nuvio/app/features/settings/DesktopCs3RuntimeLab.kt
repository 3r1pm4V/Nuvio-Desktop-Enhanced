package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.features.cloudstream.CloudStreamEpisode
import com.nuvio.app.features.cloudstream.CloudStreamLoadItem
import com.nuvio.app.features.cloudstream.CloudStreamPlaybackSource
import com.nuvio.app.features.cloudstream.CloudStreamSearchItem
import com.nuvio.app.features.cloudstream.Cs3OpenMedia
import com.nuvio.app.features.cloudstream.Cs3PortedPlaybackRequest
import com.nuvio.app.features.cloudstream.LocalCs3OpenMediaPlayback
import com.nuvio.app.features.cloudstream.LocalCs3PortedPlayback
import com.nuvio.app.features.cloudstream.DesktopCs3Result
import com.nuvio.app.features.cloudstream.desktopCs3FixtureRuntime
import com.nuvio.app.features.cloudstream.Cs3HistorySync
import com.nuvio.app.features.cloudstream.DesktopHistoryMatch
import com.nuvio.app.features.cloudstream.findHistoryCandidate
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.launch

@Composable
internal fun DesktopCs3RuntimeLab() {
    val runtime = remember { desktopCs3FixtureRuntime() }
    val scope = rememberCoroutineScope()
    val playOpenMedia = LocalCs3OpenMediaPlayback.current
    val playPortedMedia = LocalCs3PortedPlayback.current
    val history by Cs3HistorySync.state.collectAsState()
    val profile by ProfileRepository.state.collectAsState()
    val historyRows = profile.activeProfile?.profileIndex?.let(history::visibleRows).orEmpty()
    var historyMessage by remember(history.scopeKey, profile.activeProfile?.profileIndex) { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("Big Buck Bunny") }
    var results by remember { mutableStateOf(emptyList<CloudStreamSearchItem>()) }
    var detail by remember { mutableStateOf<CloudStreamLoadItem?>(null) }
    var resolvedEpisode by remember { mutableStateOf<CloudStreamEpisode?>(null) }
    var resolvedSources by remember { mutableStateOf(emptyList<CloudStreamPlaybackSource>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun launchOperation(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try { operation() } finally { busy = false }
        }
    }

    NuvioSurfaceCard {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("JVM provider port lab & open media", style = MaterialTheme.typography.titleMedium)
            Text(
                "Search Big Buck Bunny for playable open media, or Desktop for the offline episode fixture. " +
                    "Open media uses the compiled-in source adapter. Downloaded Android CS3 plugins are not executable.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { expanded = !expanded }, enabled = !busy) {
                Text(if (expanded) "Hide diagnostic" else "Open diagnostic")
            }
            if (expanded) {
                if (historyRows.isNotEmpty()) {
                    Text("Synced history — provider matching", color = MaterialTheme.colorScheme.onSurface)
                    historyRows.filterNot { it.completed }.distinctBy { it.title_key }.take(12).forEach { row ->
                        TextButton(enabled = !busy, onClick = {
                            launchOperation {
                                historyMessage = when (val matched = runtime.findHistoryCandidate(row)) {
                                    is DesktopHistoryMatch.Unavailable -> matched.reason
                                    is DesktopHistoryMatch.Candidate -> "Candidate: " + matched.detail.name +
                                        (matched.episode?.let { " · " + it.name } ?: "") +
                                        " · confirm title before playback. No stream requested."
                                }
                            }
                        }) { Text(row.title + " · " + (row.provider ?: "Unknown source")) }
                    }
                    historyMessage?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                NuvioInputField(value = query, onValueChange = { query = it.take(200) }, placeholder = "Search sample")
                NuvioPrimaryButton(text = if (busy) "Working…" else "Search built-in providers", enabled = !busy && query.isNotBlank(),
                    onClick = {
                        val term = query
                        launchOperation {
                            results = emptyList()
                            detail = null
                            resolvedEpisode = null
                            resolvedSources = emptyList()
                            val response = runtime.searchAll(term)
                            results = response.values.flatMap { result ->
                                when (result) {
                                    is DesktopCs3Result.Success -> result.value
                                    is DesktopCs3Result.Failure -> emptyList()
                                }
                            }
                            val failed = response.values.count { it is DesktopCs3Result.Failure }
                            message = "${results.size} results" + if (failed > 0) " · $failed providers failed" else ""
                        }
                    })
                results.forEach { item ->
                    TextButton(enabled = !busy, onClick = {
                        launchOperation {
                            detail = null
                            resolvedEpisode = null
                            resolvedSources = emptyList()
                            when (val result = runtime.load(item)) {
                                is DesktopCs3Result.Success -> detail = result.value
                                is DesktopCs3Result.Failure -> message = result.message
                            }
                        }
                    }) { Text("${item.name} (${item.providerId})") }
                }
                detail?.let { loaded ->
                    Text(loaded.name + if (loaded.episodes.isNotEmpty()) " · ${loaded.episodes.size} episodes" else "")
                    loaded.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (loaded.providerId == Cs3OpenMedia.providerId && loaded.data == Cs3OpenMedia.contentId) {
                        Text(Cs3OpenMedia.licenseUrl, style = MaterialTheme.typography.bodySmall)
                        if (playOpenMedia != null) {
                            TextButton(enabled = !busy, onClick = {
                                launchOperation {
                                    when (val result = runtime.resolve(loaded)) {
                                        is DesktopCs3Result.Success -> {
                                            val source = result.value.singleOrNull()
                                            if (source != null && source == Cs3OpenMedia.source) playOpenMedia(source, false)
                                            else message = "No allowed media source."
                                        }
                                        is DesktopCs3Result.Failure -> message = result.message
                                    }
                                }
                            }) { Text("Play / Resume") }
                            TextButton(enabled = !busy, onClick = {
                                launchOperation {
                                    when (val result = runtime.resolve(loaded)) {
                                        is DesktopCs3Result.Success -> {
                                            val source = result.value.singleOrNull()
                                            if (source != null && source == Cs3OpenMedia.source) playOpenMedia(source, true)
                                            else message = "No allowed media source."
                                        }
                                        is DesktopCs3Result.Failure -> message = result.message
                                    }
                                }
                            }) { Text("Play from beginning") }
                        }
                    }
                    if (loaded.episodes.isEmpty() && loaded.providerId != Cs3OpenMedia.providerId && playPortedMedia != null) {
                        TextButton(enabled = !busy, onClick = {
                            launchOperation {
                                resolvedEpisode = null
                                resolvedSources = emptyList()
                                when (val result = runtime.resolve(loaded)) {
                                    is DesktopCs3Result.Success -> resolvedSources = result.value
                                    is DesktopCs3Result.Failure -> message = result.message
                                }
                            }
                        }) { Text("Resolve movie links") }
                    }
                    loaded.episodes.forEach { episode ->
                        TextButton(enabled = !busy, onClick = {
                            launchOperation {
                                resolvedEpisode = episode
                                resolvedSources = emptyList()
                                when (val result = runtime.resolve(loaded, episode)) {
                                    is DesktopCs3Result.Success -> {
                                        if (loaded.providerId == "builtin-fixture") {
                                            message = result.value.joinToString("\n") {
                                                "${episode.name} → ${it.name}\n${it.url} (fixture, not playable)"
                                            }
                                        } else {
                                            resolvedSources = result.value
                                        }
                                    }
                                    is DesktopCs3Result.Failure -> message = result.message
                                }
                            }
                        }) { Text("Resolve ${episode.name}") }
                    }
                    if (resolvedSources.isNotEmpty() && playPortedMedia != null) {
                        resolvedSources.forEach { source ->
                            TextButton(enabled = !busy, onClick = {
                                val ep = resolvedEpisode
                                val contentId = if (ep != null) {
                                    "cs3port:${loaded.providerId}:${loaded.data}:${ep.season ?: 1}:${ep.episode ?: ep.name}"
                                } else {
                                    "cs3port:${loaded.providerId}:${loaded.data}"
                                }
                                message = "CS3 playback requested."
                                playPortedMedia(
                                    Cs3PortedPlaybackRequest(
                                        providerId = loaded.providerId,
                                        title = loaded.name,
                                        contentType = loaded.type.nuvioType,
                                        contentId = contentId,
                                        seasonNumber = ep?.season,
                                        episodeNumber = ep?.episode,
                                        episodeTitle = ep?.name,
                                        posterUrl = loaded.posterUrl,
                                        source = source,
                                    )
                                )
                            }) { Text("Play: ${source.name}") }
                        }
                    }
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
