package com.nuvio.app.features.cloudstream

import java.text.Normalizer
import java.util.Locale

// Preserve diacritics and punctuation; normalize only Unicode representation, spaces and case.
internal fun historyLabel(value: String): String =
    Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
        .replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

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
    val item = results.filter {
        it.providerId == providerId && it.type.nuvioType == row.content_type &&
            historyLabel(it.name) == historyLabel(row.title)
    }.distinctBy { it.data }.singleOrNull()
        ?: return DesktopHistoryMatch.Unavailable("No unique exact title match. Choose the title manually.")
    val detail = when (val loaded = load(item)) {
        is DesktopCs3Result.Success -> loaded.value
        is DesktopCs3Result.Failure -> return DesktopHistoryMatch.Unavailable(loaded.message)
    }
    if (detail.providerId != providerId || detail.type.nuvioType != row.content_type ||
        historyLabel(detail.name) != historyLabel(row.title)) {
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
    if (targetProviderId == detail.providerId || detail.year == null) return null
    if (detail.type.nuvioType !in setOf("movie", "series")) return null
    val candidates = (search(targetProviderId, detail.name) as? DesktopCs3Result.Success<List<CloudStreamSearchItem>>)?.value ?: return null
    val item = candidates.filter {
        it.providerId == targetProviderId && it.year == detail.year &&
            it.type.nuvioType == detail.type.nuvioType && historyLabel(it.name) == historyLabel(detail.name)
    }.distinctBy { it.data }.singleOrNull() ?: return null
    val loaded = (load(item) as? DesktopCs3Result.Success<CloudStreamLoadItem>)?.value ?: return null
    if (loaded.year != detail.year || loaded.type.nuvioType != detail.type.nuvioType ||
        historyLabel(loaded.name) != historyLabel(detail.name)) return null
    if (detail.type.nuvioType == "movie") {
        return if (episode == null && detail.episodes.isEmpty() && loaded.episodes.isEmpty()) loaded to null else null
    }
    if (episode == null || episode.numberInferred || episode.season == null || episode.episode == null) return null
    val match = loaded.episodes.filter {
        !it.numberInferred && it.season == episode.season && it.episode == episode.episode
    }.singleOrNull() ?: return null
    return loaded to match
}
