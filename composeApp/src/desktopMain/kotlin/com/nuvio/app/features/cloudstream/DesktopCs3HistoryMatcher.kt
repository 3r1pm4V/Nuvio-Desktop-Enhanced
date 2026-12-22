package com.nuvio.app.features.cloudstream

import java.text.Normalizer
import java.util.Locale

private val multiSpaceRegex = Regex("\\s+")

// Preserve diacritics and punctuation; normalize only Unicode representation, spaces and case.
internal fun historyLabel(value: String): String =
    Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
        .replace(multiSpaceRegex, " ").lowercase(Locale.ROOT)

/** A candidate is deliberately NOT a playback descriptor. The title needs human confirmation,
 * since v1 history carries no canonical film ID/year. Never resolve by search-result/list index. */
internal sealed interface DesktopHistoryMatch {
    data class Candidate(
        val detail: CloudStreamLoadItem,
        val episode: CloudStreamEpisode?,
        val positionMs: Long,
        val durationMs: Long,
    ) : DesktopHistoryMatch
    data class Unavailable(val reason: String) : DesktopHistoryMatch
}

internal suspend fun DesktopCs3Runtime.findHistoryCandidate(row: Cs3HistoryRow, refresh: Boolean = false): DesktopHistoryMatch {
    if (!row.valid() || row.completed) return DesktopHistoryMatch.Unavailable("History entry is invalid or completed.")
    val label = row.provider ?: return DesktopHistoryMatch.Unavailable("No provider identity in this history entry.")
    val providerId = historyProviderIds(label).singleOrNull()
        ?: return DesktopHistoryMatch.Unavailable("No uniquely approved provider for this history source.")
    if (row.title.length > 200) return DesktopHistoryMatch.Unavailable("Title requires manual search.")
    val results = when (val search = search(providerId, row.title, refresh = refresh)) {
        is DesktopCs3Result.Success -> search.value
        is DesktopCs3Result.Failure -> return DesktopHistoryMatch.Unavailable(search.message)
    }
    val targetTitle = historyLabel(row.title)
    fun matchesTitle(name: String, originalName: String?): Boolean =
        historyLabel(name) == targetTitle ||
            (originalName != null && historyLabel(originalName) == targetTitle)

    val item = results.filter {
        it.providerId == providerId && it.type.nuvioType == row.content_type &&
            matchesTitle(it.name, it.originalName)
    }.distinctBy { it.data }.singleOrNull()
        ?: return DesktopHistoryMatch.Unavailable("No unique exact title match. Choose the title manually.")
    val detail = when (val loaded = load(item)) {
        is DesktopCs3Result.Success -> loaded.value
        is DesktopCs3Result.Failure -> return DesktopHistoryMatch.Unavailable(loaded.message)
    }
    if (detail.providerId != providerId || detail.type.nuvioType != row.content_type ||
        !matchesTitle(detail.name, detail.originalName)) {
        return DesktopHistoryMatch.Unavailable("Loaded title does not match the synced history.")
    }
    val episode = when (row.content_type) {
        "movie" -> {
            if (detail.episodes.isNotEmpty() || row.episode != null || row.season != null)
                return DesktopHistoryMatch.Unavailable("Movie/episode identity is ambiguous.")
            null
        }
        "series" -> {
            val number = row.episode ?: return DesktopHistoryMatch.Unavailable("History has no explicit episode number.")
            detail.episodes.filter { it.season == row.season && it.episode == number && !it.numberInferred }
                .singleOrNull() ?: return DesktopHistoryMatch.Unavailable("No unique explicit season/episode match.")
        }
        else -> return DesktopHistoryMatch.Unavailable("Unsupported history type.")
    }
    return DesktopHistoryMatch.Candidate(detail, episode, row.position_ms, row.duration_ms)
}

/** Catalog-only alternative match: verify exact title, year and explicit episode.
 * A caller must still ask the user to confirm the alternate provider. */
internal suspend fun DesktopCs3Runtime.findCatalogAlternative(
    detail: CloudStreamLoadItem,
    episode: CloudStreamEpisode?,
    targetProviderId: String,
): Pair<CloudStreamLoadItem, CloudStreamEpisode?>? {
    if (targetProviderId == detail.providerId) return null
    if (detail.tmdbId == null && detail.year == null) return null
    if (detail.type.nuvioType !in setOf("movie", "series")) return null
    val detailLabels = listOfNotNull(detail.name, detail.originalName).map(::historyLabel).toSet()
    val queries = listOfNotNull(detail.name, detail.originalName).distinctBy(::historyLabel)
    var loaded: CloudStreamLoadItem? = null
    for (query in queries) {
        val candidates = (search(targetProviderId, query) as? DesktopCs3Result.Success<List<CloudStreamSearchItem>>)?.value ?: continue
        val filtered = candidates.filter { item ->
            item.providerId == targetProviderId &&
                item.type.nuvioType == detail.type.nuvioType &&
                (detail.year == null || item.year == null || item.year == detail.year) &&
                listOfNotNull(item.name, item.originalName).any { historyLabel(it) in detailLabels }
        }.distinctBy { it.data }
        val candidate = filtered.singleOrNull()
            ?: if (detail.tmdbId != null && candidates.count { it.providerId == targetProviderId && it.type.nuvioType == detail.type.nuvioType } == 1) {
                candidates.single { it.providerId == targetProviderId && it.type.nuvioType == detail.type.nuvioType }
            } else null
        if (candidate == null) continue
        val resolved = (load(candidate) as? DesktopCs3Result.Success<CloudStreamLoadItem>)?.value ?: continue
        val tmdbMatch = detail.tmdbId != null && resolved.tmdbId != null && detail.tmdbId == resolved.tmdbId
        val fallbackTitleMatch = detail.year != null && resolved.year == detail.year &&
            listOfNotNull(resolved.name, resolved.originalName).any { historyLabel(it) in detailLabels }
        if (resolved.type.nuvioType == detail.type.nuvioType && (tmdbMatch || fallbackTitleMatch)) {
            loaded = resolved
            break
        }
    }
    if (loaded == null) return null
    if (detail.type.nuvioType == "movie") {
        return if (episode == null && detail.episodes.isEmpty() && loaded.episodes.isEmpty()) loaded to null else null
    }
    if (episode == null || episode.numberInferred || episode.season == null || episode.episode == null) return null
    val match = loaded.episodes.filter {
        !it.numberInferred && it.season == episode.season && it.episode == episode.episode
    }.singleOrNull() ?: return null
    return loaded to match
}
