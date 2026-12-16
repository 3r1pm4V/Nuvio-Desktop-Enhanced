package com.nuvio.app.features.cloudstream

private val explicitEpisodeLabel = Regex(
    """(?i)^(?:(?:tập|tap|episode|ep\.?|e)\s*)?(\d{1,4})$"""
)
private val explicitSeasonEpisodeLabel = Regex("""(?i)^s(\d{1,3})\s*e(\d{1,4})$""")

// TV series without episode numbers follow the provider's stable list order,
// after sorting declared season/episode metadata as in the CS3 host. A title
// is only a label, not a playback identifier. Inferred numbering is never
// used to recover a different payload after a provider reload.
internal fun CloudStreamLoadItem.normalizedEpisodeMetadata(animeResponse: Boolean = false): CloudStreamLoadItem {
    if (episodes.isEmpty()) return this
    if (episodes.any { it.numberInferred }) return this // already normalized
    val ordered = if (animeResponse) episodes else episodes.sortedBy {
        (it.season?.toLong()?.times(10_000L) ?: 0L) + (it.episode?.toLong() ?: 0L)
    }
    val inferred = if (animeResponse) {
        // Keep the existing anime/dub variant behavior; do not number across variants.
        ordered.map { row ->
            val label = row.name.substringBefore(" · ").trim()
            val pair = explicitSeasonEpisodeLabel.matchEntire(label)
            val number = pair?.groupValues?.get(2)?.toIntOrNull()
                ?: explicitEpisodeLabel.matchEntire(label)?.groupValues?.get(1)?.toIntOrNull()
            row.copy(
                season = row.season ?: pair?.groupValues?.get(1)?.toIntOrNull(),
                episode = row.episode ?: number?.takeIf { it > 0 },
                numberInferred = row.episode == null && number != null && number > 0,
            )
        }
    } else {
        ordered.mapIndexed { index, row ->
            val number = row.episode ?: (index + 1)
            val label = row.name.substringBefore(" · ").trim()
            val generic = label.equals("Episode", ignoreCase = true) ||
                explicitEpisodeLabel.matches(label) || explicitSeasonEpisodeLabel.matches(label)
            row.copy(
                name = if (generic) "Episode $number" else row.name,
                episode = number,
                numberInferred = row.episode == null,
            )
        }
    }
    val knownSeasons = inferred.mapNotNull { it.season }.toSet()
    val singleSeason = if (knownSeasons.isEmpty() || knownSeasons == setOf(1)) 1 else null
    return copy(
        type = if (type.nuvioType == "movie") CloudStreamTvType.TvSeries else type,
        episodes = inferred.map { row ->
            if (row.season == null && row.episode != null && singleSeason != null)
                row.copy(season = singleSeason)
            else row
        },
    )
}
