package com.nuvio.app.features.cloudstream

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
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
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    runtime: DesktopCs3Runtime, detail: CloudStreamLoadItem, episode: CloudStreamEpisode?, source: CloudStreamPlaybackSource,
    resumeMs: Long? = null, historyUpdatedAtMs: Long? = null,
): Cs3PortedPlaybackRequest {
    // Keep the existing 0.8.5 ported identity format for native local history.
    val id = cs3PortedVideoId(detail, episode)
    return Cs3PortedPlaybackRequest(
        providerId = detail.providerId, title = detail.name, contentType = detail.type.nuvioType,
        contentId = id, seasonNumber = episode?.season, episodeNumber = episode?.episode,
        episodeTitle = episode?.name, posterUrl = detail.posterUrl, source = source,
        initialPositionMs = resumeMs, historyUpdatedAtMs = historyUpdatedAtMs,
        session = Cs3PortedSession(detail) { selected ->
            when (val result = runtime.resolve(detail, selected)) {
                is DesktopCs3Result.Success -> result.value
                is DesktopCs3Result.Failure -> emptyList()
            }
        },
    )
}

@Composable
internal actual fun Cs3ProviderSearchSection(query: String) {
    val runtime = remember { sharedDesktopCs3Runtime }
    val play = LocalCs3PortedPlayback.current
    val active = LocalScreenActive.current
    var enabled by remember { mutableStateOf(providerNames.keys.filter { DesktopProviderPreferences.enabled(it) }.toSet()) }
    var retry by remember(query, enabled) { mutableStateOf(0) }
    var results by remember(query, enabled, retry) { mutableStateOf(emptyList<CloudStreamSearchItem>()) }
    var status by remember(query, enabled, retry) { mutableStateOf("") }
    var selected by remember(query, enabled) { mutableStateOf<CloudStreamSearchItem?>(null) }
    var searching by remember(query, enabled, retry) { mutableStateOf(false) }
    LaunchedEffect(query, enabled, active, retry) {
        if (!active || query.isBlank() || enabled.isEmpty()) return@LaunchedEffect
        searching = true
        status = "Searching CS3 providers…"
        delay(350)
        val response = enabled.map { id -> async { id to runtime.search(id, query, refresh = retry > 0) } }.awaitAll()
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
        searching = false
    }
    val colors = MaterialTheme.nuvio.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("CS3 providers", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        Row {
            providerNames.forEach { (id, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = id in enabled, onCheckedChange = { checked ->
                        DesktopProviderPreferences.set(id, checked)
                        enabled = if (checked) enabled + id else enabled - id
                    })
                    Text(label, color = colors.textPrimary)
                }
            }
        }
        if (enabled.isEmpty()) Text("Enable a provider to search.", color = colors.textSecondary)
        else if (status.isNotBlank()) Text(status, color = colors.textSecondary)
        if (active && query.isNotBlank() && enabled.isNotEmpty() && !searching) {
            TextButton(onClick = { retry++ }) { Text("Search again", color = colors.textPrimary) }
        }
        if (results.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(results) { item ->
                    ProviderSearchCard(item, enabled = play != null, onClick = { selected = item })
                }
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
private fun ProviderSearchCard(item: CloudStreamSearchItem, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.width(152.dp).clip(shape).clickable(enabled = enabled, onClick = onClick).padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(shape).background(colors.surfaceCard),
            contentAlignment = Alignment.Center,
        ) {
            val placeholder = ColorPainter(colors.surfaceElevated)
            if (!item.posterUrl.isNullOrBlank()) {
                NuvioAsyncImage(
                    model = item.posterUrl, contentDescription = item.name,
                    modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop,
                    placeholder = placeholder, error = placeholder,
                )
            } else {
                Text(item.name, modifier = Modifier.padding(8.dp), color = colors.textSecondary,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(item.name, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(providerName(item.providerId), item.year?.toString()).joinToString(" · "),
            color = colors.textSecondary, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ProviderTitleDialog(
    runtime: DesktopCs3Runtime, item: CloudStreamSearchItem,
    onDismiss: () -> Unit, onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) {
    var detail by remember(item) { mutableStateOf<CloudStreamLoadItem?>(null) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    var retry by remember(item) { mutableStateOf(0) }
    LaunchedEffect(item, retry) {
        error = null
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
        dismissButton = { if (error != null) TextButton(onClick = { retry++ }) { Text("Retry") } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
internal actual fun Cs3HistoryPlaybackDialog(
    row: Cs3HistoryRow, startFromBeginning: Boolean, onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) {
    val runtime = remember { sharedDesktopCs3Runtime }
    val colors = MaterialTheme.nuvio.colors
    var retry by remember(row) { mutableStateOf(0) }
    var matched by remember(row, retry) { mutableStateOf<DesktopHistoryMatch?>(null) }
    LaunchedEffect(row, retry) { matched = runtime.findHistoryCandidate(row, refresh = retry > 0) }
    when (val candidate = matched) {
        is DesktopHistoryMatch.Candidate -> {
            if (!DesktopProviderPreferences.enabled(candidate.detail.providerId)) {
                AlertDialog(onDismissRequest = onDismiss, title = { Text(row.title) },
                    containerColor = colors.surfaceDialog, titleContentColor = colors.textPrimary, textContentColor = colors.textPrimary,
                    text = { Text("This provider is disabled. Enable it in Search.") },
                    confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
            } else {
                ProviderResolveDialog(runtime, candidate.detail, candidate.episode,
                    if (startFromBeginning) 0L else candidate.positionMs,
                    onDismiss, onPlay, historyUpdatedAtMs = row.last_watched)
            }
        }
        else -> AlertDialog(
            onDismissRequest = onDismiss, title = { Text(row.title) },
            containerColor = colors.surfaceDialog, titleContentColor = colors.textPrimary, textContentColor = colors.textPrimary,
            text = {
                if (candidate == null) CircularProgressIndicator()
                else Text((candidate as DesktopHistoryMatch.Unavailable).reason +
                    " Your Android watch progress is preserved. Search manually if necessary.")
            },
            dismissButton = { if (candidate != null) TextButton(onClick = { retry++ }) { Text("Retry", color = colors.textPrimary) } },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = colors.textPrimary) } },
        )
    }
}

internal sealed interface DesktopCs3PlaybackStep {
    data object ChooseEpisode : DesktopCs3PlaybackStep
    data class Resolving(val episode: CloudStreamEpisode?) : DesktopCs3PlaybackStep
    data class Ready(val episode: CloudStreamEpisode?, val sources: List<CloudStreamPlaybackSource>) : DesktopCs3PlaybackStep
    data class Failed(val episode: CloudStreamEpisode?, val message: String, val embedChoices: List<DesktopCs3EmbedChoice> = emptyList()) : DesktopCs3PlaybackStep
}

internal fun resolvedPlaybackStep(
    episode: CloudStreamEpisode?,
    result: DesktopCs3Result<List<CloudStreamPlaybackSource>>,
): DesktopCs3PlaybackStep = when (result) {
    is DesktopCs3Result.Success -> if (result.value.isNotEmpty()) {
        DesktopCs3PlaybackStep.Ready(episode, result.value)
    } else DesktopCs3PlaybackStep.Failed(episode, "No supported playback source.")
    is DesktopCs3Result.Failure -> DesktopCs3PlaybackStep.Failed(episode, result.message, result.embedChoices)
}

@Composable
internal fun ProviderResolveDialog(
    runtime: DesktopCs3Runtime,
    detail: CloudStreamLoadItem,
    matchedEpisode: CloudStreamEpisode?,
    historyPositionMs: Long?,
    onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
    historyUpdatedAtMs: Long? = null,
    localHistory: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.nuvio.colors
    var step by remember(detail, matchedEpisode) {
        mutableStateOf<DesktopCs3PlaybackStep>(DesktopCs3PlaybackStep.ChooseEpisode)
    }
    var resume by remember(detail, historyPositionMs) { mutableStateOf(historyPositionMs ?: 0L) }
    var activeDetail by remember(detail) { mutableStateOf(detail) }
    var alternative by remember(detail) { mutableStateOf<Pair<CloudStreamLoadItem, CloudStreamEpisode?>?>(null) }
    var findingAlternative by remember(detail) { mutableStateOf(false) }
    var alternativeMessage by remember(detail) { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    var browserMessage by remember(detail) { mutableStateOf("") }
    var embedOpen by remember(detail) { mutableStateOf(false) }
    var embedMessage by remember(detail) { mutableStateOf("") }
    fun resolve(episode: CloudStreamEpisode?) {
        if (step is DesktopCs3PlaybackStep.Resolving || findingAlternative || embedOpen) return
        embedMessage = ""
        alternative = null
        alternativeMessage = ""
        browserMessage = ""
        val target = activeDetail
        step = DesktopCs3PlaybackStep.Resolving(episode)
        scope.launch {
            step = resolvedPlaybackStep(episode, runtime.resolve(target, episode))
        }
    }
    val current = step
    AlertDialog(
        onDismissRequest = { if (!embedOpen) onDismiss() },
        containerColor = colors.surfaceDialog,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textPrimary,
        title = { Text(activeDetail.name) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(listOfNotNull(providerName(activeDetail.providerId), activeDetail.year?.toString(),
                    activeDetail.type.nuvioType,
                    activeDetail.tmdbId?.let { "TMDb ${it.substringAfter(':')}" },
                    activeDetail.episodes.size.takeIf { it > 0 }?.let { "$it episodes" })
                    .joinToString(" · "), color = colors.textSecondary)
                // The episode list and the source list are mutually exclusive. Reset scroll
                // when changing steps, so a long series can never hide the resolved sources.
                key(current is DesktopCs3PlaybackStep.ChooseEpisode) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 390.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        when (current) {
                            DesktopCs3PlaybackStep.ChooseEpisode -> {
                                item {
                                    activeDetail.description?.takeIf { it.isNotBlank() }?.let {
                                        Text(it, color = colors.textSecondary, maxLines = 4, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (historyPositionMs != null) {
                                    item {
                                        Text(if (localHistory) "From Windows history. Confirm the saved episode before playing." else "From Android history. Confirm the title and episode before playing. Watching the confirmed episode updates its shared progress; alternate editions with mismatched duration stay local.")
                                        Text("Saved position: ${historyPositionMs / 60_000} min ${(historyPositionMs / 1000) % 60} sec")
                                        matchedEpisode?.let { Text(it.name) }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = resume == 0L, onCheckedChange = {
                                                resume = if (it) 0L else historyPositionMs
                                            })
                                            Text("Start from beginning")
                                        }
                                        NuvioPrimaryButton(text = "Confirm title & find source", onClick = { resolve(matchedEpisode) })
                                    }
                                } else if (detail.episodes.isEmpty()) {
                                    item { NuvioPrimaryButton(text = "Find playback source", onClick = { resolve(null) }) }
                                } else {
                                    item { Text("Choose episode", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall) }
                                    items(detail.episodes) { episode ->
                                        TextButton(onClick = { resolve(episode) }, modifier = Modifier.fillMaxWidth()) {
                                            Text(episode.name, color = colors.textPrimary)
                                        }
                                    }
                                }
                            }
                            is DesktopCs3PlaybackStep.Resolving -> item {
                                Text(current.episode?.name ?: "Movie", style = MaterialTheme.typography.titleMedium)
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    CircularProgressIndicator()
                                    Text("Finding playback sources…", color = colors.textSecondary)
                                }
                            }
                            is DesktopCs3PlaybackStep.Ready -> {
                                item {
                                    Text(current.episode?.name ?: "Movie", style = MaterialTheme.typography.titleMedium)
                                    Text("Choose playback source · ${current.sources.size}", color = colors.textSecondary)
                                }
                                items(current.sources) { source ->
                                    NuvioPrimaryButton(text = "Play · " + source.name, onClick = {
                                        onPlay(playbackRequest(runtime, activeDetail, current.episode, source, historyPositionMs?.let { resume }, historyUpdatedAtMs))
                                    })
                                }
                            }
                            is DesktopCs3PlaybackStep.Failed -> item {
                                Text(current.episode?.name ?: "Movie", style = MaterialTheme.typography.titleMedium)
                                Text(current.message, color = colors.textPrimary)
                                if (DesktopHostOs.current == DesktopHostOs.WINDOWS && current.embedChoices.isNotEmpty()) {
                                    Text("Open the provider player in a separate window. Seek manually; embedded progress is not synced.", color = colors.textSecondary)
                                    if (resume > 0) Text("Saved position: ${resume / 60_000}m ${(resume / 1000) % 60}s", color = colors.textSecondary)
                                    if (embedOpen) Text("Provider player open…", color = colors.textSecondary)
                                    else if (!findingAlternative) current.embedChoices.forEach { choice ->
                                        NuvioPrimaryButton(text = "Play embedded · " + choice.name, onClick = {
                                            embedOpen = true
                                            embedMessage = ""
                                            scope.launch {
                                                try {
                                                    val opened = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            NativePlayerBridge.ensureLoaded()
                                                            NativePlayerBridge.openProviderEmbed(choice.url)
                                                        }.getOrDefault(false)
                                                    }
                                                    embedMessage = if (opened) "Provider window closed." else "Could not open the embedded player. Check WebView2 or try the provider website."
                                                } finally { embedOpen = false }
                                            }
                                        })
                                    }
                                    if (embedMessage.isNotBlank()) Text(embedMessage, color = colors.textSecondary)
                                }
                                if (!embedOpen) {
                                NuvioPrimaryButton(text = "Retry", onClick = { resolve(current.episode) })
                                val officialPage = nguonCOfficialTitlePage(activeDetail.providerId, activeDetail.data)
                                if (officialPage != null && current.message in setOf(
                                        NguonCSourceIssue.EmbedOnly.message, NguonCSourceIssue.NoDirect.message,
                                    )) {
                                    TextButton(onClick = {
                                        browserMessage = if (runCatching { uriHandler.openUri(officialPage) }.isSuccess) {
                                            "Opened the provider page in your browser. Select the episode and seek manually; browser progress is not synced."
                                        } else "Could not open the default browser."
                                    }) { Text("Open NguonC website", color = colors.textPrimary) }
                                    if (browserMessage.isNotBlank()) Text(browserMessage, color = colors.textSecondary)
                                }
                                // Only offer a catalog match. No embed extraction or automatic playback.
                                val other = providerNames.keys.firstOrNull {
                                    it != activeDetail.providerId && DesktopProviderPreferences.enabled(it)
                                }
                                if (other != null && !findingAlternative && alternative == null) {
                                    TextButton(onClick = {
                                        findingAlternative = true
                                        alternativeMessage = ""
                                        val target = activeDetail
                                        scope.launch {
                                            alternative = runtime.findCatalogAlternative(target, current.episode, other)
                                            findingAlternative = false
                                            if (alternative == null) alternativeMessage = "No unique matching title, year and episode."
                                        }
                                    }) { Text("Find matching title in " + providerName(other)) }
                                }
                                if (findingAlternative) CircularProgressIndicator()
                                if (alternativeMessage.isNotBlank()) Text(alternativeMessage, color = colors.textSecondary)
                                alternative?.let { (candidate, candidateEpisode) ->
                                    Text("${candidate.name} · ${candidate.year} · ${providerName(candidate.providerId)}")
                                    candidateEpisode?.let { Text(it.name) }
                                    NuvioPrimaryButton(text = "Confirm alternate provider", onClick = {
                                        activeDetail = candidate
                                        resolve(candidateEpisode)
                                    })
                                }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (current !is DesktopCs3PlaybackStep.ChooseEpisode && current !is DesktopCs3PlaybackStep.Resolving) {
                TextButton(enabled = !findingAlternative && !embedOpen, onClick = {
                    activeDetail = detail
                    alternative = null
                    alternativeMessage = ""
                    step = DesktopCs3PlaybackStep.ChooseEpisode
                }) {
                    Text(if (historyPositionMs != null) "Back" else "Choose another episode", color = colors.textPrimary)
                }
            }
        },
        confirmButton = { TextButton(enabled = !embedOpen, onClick = onDismiss) { Text("Close", color = colors.textPrimary) } },
    )
}

@Composable
internal actual fun Cs3PortedHistoryPlaybackDialog(
    item: ContinueWatchingItem,
    startFromBeginning: Boolean,
    onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) {
    val colors = MaterialTheme.nuvio.colors
    val runtime = remember { sharedDesktopCs3Runtime }
    val provider = item.parentMetaId.substringAfter(':').substringBefore(':')
    val rawId = item.parentMetaId.removePrefix("cs3port:" + provider + ":")
    // Older Windows builds used the episode ID as both parent and video ID.
    val legacyEpisodeParent = item.parentMetaId == item.videoId && item.parentMetaType == "series"
    val slug = if (legacyEpisodeParent) rawId.substringBefore(':') else rawId
    var retry by remember(item) { mutableStateOf(0) }
    var selection by remember(item, retry) { mutableStateOf<Pair<CloudStreamLoadItem, CloudStreamEpisode?>?>(null) }
    var error by remember(item, retry) { mutableStateOf<String?>(null) }
    LaunchedEffect(item, retry) {
        if (!Cs3HistoryIdentity.isPorted(item.parentMetaId) || !Regex("[A-Za-z0-9_-]{1,300}").matches(slug) ||
            !DesktopProviderPreferences.enabled(provider)) {
            error = "Source unavailable or disabled. Search for this title again."
            return@LaunchedEffect
        }
        val type = if (item.parentMetaType == "movie") CloudStreamTvType.Movie else CloudStreamTvType.TvSeries
        when (val result = runtime.load(CloudStreamSearchItem(provider, slug, item.title, type))) {
            is DesktopCs3Result.Success -> {
                val detail = result.value
                val episode = detail.episodes.singleOrNull { cs3PortedVideoId(detail, it) == item.videoId }
                val exactParent = cs3PortedTitleId(detail) == item.parentMetaId ||
                    (legacyEpisodeParent && episode != null && cs3PortedVideoId(detail, episode) == item.parentMetaId)
                val exact = exactParent &&
                    detail.type.nuvioType == item.parentMetaType &&
                    (episode != null || (detail.type.nuvioType == "movie" &&
                        detail.episodes.isEmpty() && item.videoId == item.parentMetaId))
                if (exact) selection = detail to episode
                else error = "Saved episode could not be matched. Your progress is preserved."
            }
            is DesktopCs3Result.Failure -> error = result.message
        }
    }
    val ready = selection
    if (ready != null) {
        ProviderResolveDialog(runtime, ready.first, ready.second,
            if (startFromBeginning) 0L else item.resumePositionMs,
            onDismiss, onPlay, localHistory = true)
    } else AlertDialog(
        onDismissRequest = onDismiss, title = { Text(item.title) },
        containerColor = colors.surfaceDialog, titleContentColor = colors.textPrimary, textContentColor = colors.textPrimary,
        text = { if (error == null) CircularProgressIndicator() else Text(error.orEmpty()) },
        dismissButton = { if (error != null) TextButton(onClick = { retry++ }) { Text("Retry", color = colors.textPrimary) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = colors.textPrimary) } },
    )
}
