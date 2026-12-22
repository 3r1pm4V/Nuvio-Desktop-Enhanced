package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.toContinueWatchingItem
import kotlinx.serialization.Serializable

// These are display-only history references, never a playback route or a provider identity.
internal object Cs3HistoryIdentity {
    private val localPattern = Regex("cs3local:[0-9a-f]{64}")
    private val portedSkyPattern = Regex("cs3port:sky-[0-9a-f]{32}:[0-9a-f]{64}(:[0-9]+:[0-9]+)?")
    private val portedDirectPattern = Regex("cs3port:(kkphim|nguonc):[a-zA-Z0-9_-]{1,300}")
    private val seasonEpisodeSuffixPattern = Regex("[0-9]+:[0-9]+")
    fun isLocal(id: String) = localPattern.matches(id)
    fun isDisplay(id: String) = id.startsWith("cs3history:")
    fun isPorted(id: String) = id.startsWith("cs3port:kkphim:") || id.startsWith("cs3port:nguonc:") || portedSkyPattern.matches(id)
    fun portedTitleKey(id: String): String? = id.takeIf { portedDirectPattern.matches(it) }?.let {
        sha256Hex(("cs3-history-ported-title-v1:" + it).encodeToByteArray())
    }
    fun portedEpisodeKey(parent: String, video: String): String? =
        if (portedTitleKey(parent) != null && (video == parent ||
                (video.startsWith(parent + ":") && seasonEpisodeSuffixPattern.matches(video.removePrefix(parent + ":")))))
            sha256Hex(("cs3-history-ported-episode-v1:" + parent + ":" + video).encodeToByteArray())
        else null
    fun titleKey(id: String): String? = id.takeIf(::isLocal)?.let {
        sha256Hex(("cs3-history-title-v1:" + it).encodeToByteArray())
    }
    fun episodeKey(parent: String, video: String): String? =
        if (isLocal(parent) && isLocal(video))
            sha256Hex(("cs3-history-episode-v1:" + parent + ":" + video).encodeToByteArray())
        else null
    fun scope(userId: String, profileId: Int) =
        sha256Hex(("cs3-history-profile-v1:" + userId + ":" + profileId).encodeToByteArray())
}

@Serializable
internal data class Cs3HistoryRow(
    val title_key: String,
    val episode_key: String,
    val content_type: String,
    val title: String,
    val poster: String? = null,
    val background: String? = null,
    val provider: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episode_title: String? = null,
    val position_ms: Long,
    val duration_ms: Long,
    val last_watched: Long,
    val completed: Boolean = false,
) {
    fun valid(): Boolean =
        keyPattern.matches(title_key) && keyPattern.matches(episode_key) &&
            content_type in setOf("movie", "series") &&
            cleanLabel(title, 300) == title &&
            title.isNotBlank() && position_ms >= 0L && duration_ms > 0L &&
            position_ms <= duration_ms && duration_ms <= maxDuration &&
            last_watched > 0L &&
            (season == null || season in 0..10000) &&
            (episode == null || episode in 0..100000) &&
            (provider == null || cleanLabel(provider, 120) == provider) &&
            (episode_title == null || cleanLabel(episode_title, 200) == episode_title) &&
            (poster == null || publicArtwork(poster) == poster) &&
            (background == null || publicArtwork(background) == background)

    fun displayItem(): ContinueWatchingItem = WatchProgressEntry(
        contentType = content_type,
        parentMetaId = "cs3history:" + title_key,
        parentMetaType = content_type,
        videoId = "cs3history:" + episode_key,
        title = title, poster = poster, background = background,
        seasonNumber = season, episodeNumber = episode, episodeTitle = episode_title,
        lastPositionMs = position_ms, durationMs = duration_ms,
        lastUpdatedEpochMs = last_watched, isCompleted = completed,
    ).toContinueWatchingItem().let { item ->
        item.copy(subtitle = listOf(item.subtitle, provider.orEmpty(), "CS3 · synced history")
            .filter { it.isNotBlank() }.joinToString(" · "))
    }

    companion object {
        private val keyPattern = Regex("[0-9a-f]{64}")
        private const val maxDuration = 7L * 24 * 60 * 60 * 1000
        fun from(entry: WatchProgressEntry): Cs3HistoryRow? {
            val titleKey = Cs3HistoryIdentity.titleKey(entry.parentMetaId) ?: return null
            val episodeKey = Cs3HistoryIdentity.episodeKey(entry.parentMetaId, entry.videoId) ?: return null
            return fromKeys(entry, titleKey, episodeKey, cleanLabel(entry.providerName, 120))
        }
        fun fromPorted(entry: WatchProgressEntry): Cs3HistoryRow? {
            val titleKey = Cs3HistoryIdentity.portedTitleKey(entry.parentMetaId) ?: return null
            val episodeKey = Cs3HistoryIdentity.portedEpisodeKey(entry.parentMetaId, entry.videoId) ?: return null
            val providerId = entry.parentMetaId.substringAfter(':').substringBefore(':')
            if (entry.providerName?.lowercase() != providerId || entry.contentType != entry.parentMetaType) return null
            when (entry.contentType) {
                "series" -> if (entry.seasonNumber == null || entry.episodeNumber == null ||
                    entry.videoId != "${entry.parentMetaId}:${entry.seasonNumber}:${entry.episodeNumber}") return null
                "movie" -> if (entry.videoId != entry.parentMetaId || entry.seasonNumber != null || entry.episodeNumber != null) return null
                else -> return null
            }
            val provider = if (providerId == "kkphim") "KKPhim" else "NguonC"
            return fromKeys(entry, titleKey, episodeKey, provider)
        }
        private fun fromKeys(entry: WatchProgressEntry, titleKey: String, episodeKey: String, providerLabel: String?): Cs3HistoryRow? {
            val title = cleanLabel(entry.title, 300) ?: return null
            if (entry.title == entry.parentMetaId || title.startsWith("cs3local:") || title.startsWith("cs3port:") || title.startsWith("cs3history:")) return null
            return Cs3HistoryRow(
                title_key = titleKey, episode_key = episodeKey, content_type = entry.contentType,
                title = title, poster = publicArtwork(entry.poster), background = publicArtwork(entry.background),
                provider = providerLabel,
                season = entry.seasonNumber, episode = entry.episodeNumber,
                episode_title = cleanLabel(entry.episodeTitle, 200),
                position_ms = entry.lastPositionMs.coerceIn(0, entry.durationMs.coerceAtLeast(0)),
                duration_ms = entry.durationMs, last_watched = entry.lastUpdatedEpochMs,
                completed = entry.isEffectivelyCompleted,
            ).takeIf { it.valid() }
        }
    }
}

private fun cleanLabel(value: String?, max: Int): String? = value?.trim()?.take(max)
    ?.takeIf { it.isNotBlank() && it.none { ch -> ch.code < 32 || ch.code == 127 } &&
        !it.contains("://") && !it.startsWith("cs3local:") }

// Restrict to ordinary HTTPS image paths, never share query parameters or credentials.
private val artworkPattern = Regex("https://[A-Za-z0-9.-]+/[A-Za-z0-9_./%+~@!(),=-]+", RegexOption.IGNORE_CASE)
private val artworkHostPattern = Regex("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
private val historyWhitespaceRegex = Regex("\\s+")
private fun publicArtwork(value: String?): String? = value?.takeIf {
    it.length <= 500 && artworkPattern.matches(it) &&
        artworkHostPattern.matches(it.substringAfter("://").substringBefore('/')) &&
        listOf(".local", ".internal", ".lan", ".localhost").none { suffix ->
            it.substringAfter("://").substringBefore('/').endsWith(suffix, ignoreCase = true)
        } &&
        !it.contains("token", ignoreCase = true) && !it.contains("secret", ignoreCase = true) &&
        !it.contains("signature", ignoreCase = true)
}

// Device-local legacy hashes may differ for the same episode. Corroborate
// with provider, title, type, explicit episode and exact public artwork.
// No cross-provider guesses, storage changes or deletion.
private data class Cs3DisplayKey(
    val provider: String, val title: String, val type: String,
    val season: Int?, val episode: Int?, val poster: String,
)
private fun Cs3HistoryRow.displayKey(): Cs3DisplayKey? {
    val label = provider?.takeIf { it.isNotBlank() } ?: return null
    val artwork = poster ?: return null
    if (content_type == "series" && (season == null || episode == null)) return null
    if (content_type == "movie" && (season != null || episode != null)) return null
    fun normalize(value: String) = value.trim().replace(historyWhitespaceRegex, " ").lowercase()
    return Cs3DisplayKey(normalize(label), normalize(title), content_type, season, episode, artwork)
}

internal fun newestCs3DisplayRows(rows: Collection<Cs3HistoryRow>): List<Cs3HistoryRow> {
    val grouped = rows.filter { it.valid() }.groupBy { it.title_key }.values.map { group ->
        group.maxWith(compareBy<Cs3HistoryRow> { it.last_watched }.thenBy { it.episode_key })
    }
    val corroborated = grouped.filter { it.displayKey() != null }.groupBy { it.displayKey() }
        .values.map { group ->
            group.maxWith(compareBy<Cs3HistoryRow> { it.last_watched }
                .thenBy { it.completed }.thenBy { it.title_key }.thenBy { it.episode_key })
        }
    return (grouped.filter { it.displayKey() == null } + corroborated)
        .sortedByDescending { it.last_watched }
}

/** Merge display-only remote history at the Home UI boundary. Never mutate native progress or routes. */
internal fun mergeCs3HistoryItems(
    current: List<ContinueWatchingItem>,
    rows: List<Cs3HistoryRow>,
    localPlayable: Boolean,
): List<ContinueWatchingItem> {
    val latest = rows.filter { it.valid() }.groupBy { it.title_key }.mapValues { (_, group) ->
        group.maxWith(compareBy<Cs3HistoryRow> { it.last_watched }.thenBy { it.episode_key })
    }
    if (latest.isEmpty()) return current
    val displayRows = if (localPlayable) latest.values.toList() else newestCs3DisplayRows(latest.values)
    val visibleKeys = displayRows.mapTo(mutableSetOf()) { it.title_key }
    val represented = mutableSetOf<String>()
    val result = current.mapNotNull { item ->
        val key = Cs3HistoryIdentity.titleKey(item.parentMetaId) ?: return@mapNotNull item
        val row = latest[key] ?: return@mapNotNull item
        val first = represented.add(key)
        if (localPlayable) item else if (!first || row.completed || key !in visibleKeys) null else row.displayItem()
    }
    val extra = displayRows.filter { it.title_key !in represented && !it.completed }
        .sortedByDescending { it.last_watched }.map { it.displayItem() }
    return extra + result
}


// UI projection only. Keep separate providers and ambiguous editions selectable;
// collapse matching provider/episode copies without changing stored histories.
internal data class Cs3ContinueWatchingGroup(val members: List<ContinueWatchingItem>) {
    val representative: ContinueWatchingItem get() = members.first()
}

internal fun groupCs3ContinueWatching(
    items: List<ContinueWatchingItem>,
    entries: List<WatchProgressEntry>,
    rows: List<Cs3HistoryRow>,
): List<Cs3ContinueWatchingGroup> {
    val localTimes = entries.groupBy { it.parentMetaId to it.videoId }
        .mapValues { (_, records) -> records.maxOf { it.lastUpdatedEpochMs } }
    val remoteTimes = rows.groupBy { ("cs3history:" + it.title_key) to ("cs3history:" + it.episode_key) }
        .mapValues { (_, records) -> records.maxOf { it.last_watched } }
    val groups = linkedMapOf<Any, MutableList<ContinueWatchingItem>>()
    items.forEachIndexed { index, item ->
        val cs3 = Cs3HistoryIdentity.isPorted(item.parentMetaId) ||
            Cs3HistoryIdentity.isLocal(item.parentMetaId) || Cs3HistoryIdentity.isDisplay(item.parentMetaId)
        val title = item.title.trim().replace(historyWhitespaceRegex, " ").lowercase()
        val canGroup = cs3 && !item.isNextUp && !item.isPremiere && !item.isReleaseAlert &&
            title.isNotBlank() && !title.startsWith("cs3") &&
            ((item.parentMetaType == "series" && item.seasonNumber != null && item.episodeNumber != null) ||
                (item.parentMetaType == "movie" && item.seasonNumber == null && item.episodeNumber == null))
        val key: Any = if (canGroup) listOf(title, item.parentMetaType, item.seasonNumber, item.episodeNumber) else index
        groups.getOrPut(key) { mutableListOf() }.add(item)
    }
    fun timestamp(item: ContinueWatchingItem): Long {
        val key = item.parentMetaId to item.videoId
        return remoteTimes[key] ?: localTimes[key] ?: 0L
    }
    return groups.values.map { members ->
        val sorted = members.sortedWith(compareByDescending<ContinueWatchingItem> { timestamp(it) }
            .thenBy { Cs3HistoryIdentity.isDisplay(it.parentMetaId) })
        val chosen = mutableListOf<ContinueWatchingItem>()
        for (item in sorted) {
            val provider = cs3ContinueWatchingProvider(item, entries, rows)
            val duplicate = provider != null && chosen.any { prior ->
                val sameProvider = cs3ContinueWatchingProvider(prior, entries, rows) == provider
                val a = prior.durationMs
                val b = item.durationMs
                val compatibleDuration = a > 0L && b > 0L &&
                    kotlin.math.abs(a - b) <= (minOf(a, b) / 20).coerceIn(15_000L, 90_000L)
                sameProvider && compatibleDuration
            }
            if (!duplicate) chosen.add(item)
        }
        Cs3ContinueWatchingGroup(chosen)
    }
}

private fun cs3ContinueWatchingProvider(
    item: ContinueWatchingItem, entries: List<WatchProgressEntry>, rows: List<Cs3HistoryRow>,
): String? {
    val provider = when {
        Cs3HistoryIdentity.isDisplay(item.parentMetaId) -> rows.firstOrNull {
            "cs3history:" + it.title_key == item.parentMetaId && "cs3history:" + it.episode_key == item.videoId
        }?.provider
        Cs3HistoryIdentity.isPorted(item.parentMetaId) -> item.parentMetaId.substringAfter(':').substringBefore(':')
        else -> entries.firstOrNull { it.parentMetaId == item.parentMetaId && it.videoId == item.videoId }?.providerName
    }
    return when (val normalized = provider?.trim()?.lowercase()?.replace(historyWhitespaceRegex, " ")) {
        "kkphim", "kk phim" -> "kkphim"
        "nguonc", "nguồn c", "nguon c" -> "nguonc"
        else -> normalized?.takeIf { it.isNotBlank() }
    }
}

internal fun cs3ContinueWatchingSource(
    item: ContinueWatchingItem, entries: List<WatchProgressEntry>, rows: List<Cs3HistoryRow>,
): String {
    val label = when (val provider = cs3ContinueWatchingProvider(item, entries, rows)) {
        "kkphim" -> "KKPhim"
        "nguonc" -> "NguonC"
        else -> provider ?: "CS3"
    }
    val origin = if (Cs3HistoryIdentity.isDisplay(item.parentMetaId) || Cs3HistoryIdentity.isLocal(item.parentMetaId))
        "Synced history" else "Windows history"
    return "$label · $origin"
}
