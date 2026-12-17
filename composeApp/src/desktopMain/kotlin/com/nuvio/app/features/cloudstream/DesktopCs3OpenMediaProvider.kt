package com.nuvio.app.features.cloudstream

/**
 * Self-authored MainAPI-shaped source adapter for licensed open media.
 * Same ID, playback descriptor, and attribution as v0.4; no history migration.
 */
internal object OpenMediaPortSource : PortedMainApi() {
    override val providerId = Cs3OpenMedia.providerId
    override val historyAliases = setOf(Cs3OpenMedia.providerId)

    override suspend fun search(query: String): List<PortedSearch> =
        if (Cs3OpenMedia.title.contains(query, ignoreCase = true)) {
            listOf(PortedSearch(
                name = Cs3OpenMedia.title, data = Cs3OpenMedia.contentId,
                type = CloudStreamTvType.Movie, description = Cs3OpenMedia.attribution, year = 2008,
            ))
        } else emptyList()

    override suspend fun load(data: String): PortedTitle? =
        if (data == Cs3OpenMedia.contentId) PortedTitle(
            name = Cs3OpenMedia.title, data = data, type = CloudStreamTvType.Movie,
            description = Cs3OpenMedia.attribution, year = 2008,
        ) else null

    override suspend fun loadLinks(
        data: String,
        subtitleCallback: (CloudStreamSubtitle) -> Unit,
        callback: (CloudStreamPlaybackSource) -> Unit,
    ): Boolean {
        if (data != Cs3OpenMedia.contentId) return false
        callback(Cs3OpenMedia.source)
        return true
    }
}

internal object DesktopCs3OpenMediaProvider : DesktopCs3Provider by DesktopCs3PortAdapter(OpenMediaPortSource)
