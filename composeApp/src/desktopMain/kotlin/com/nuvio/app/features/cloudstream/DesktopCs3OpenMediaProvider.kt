package com.nuvio.app.features.cloudstream

/** Legal open-movie test source; streaming is explicit from the player UI. */
internal object DesktopCs3OpenMediaProvider : DesktopCs3Provider {
    override val id = Cs3OpenMedia.providerId

    override suspend fun search(query: String): List<CloudStreamSearchItem> =
        if (Cs3OpenMedia.title.contains(query, ignoreCase = true)) {
            listOf(CloudStreamSearchItem(
                providerId = id,
                data = Cs3OpenMedia.contentId,
                name = Cs3OpenMedia.title,
                type = CloudStreamTvType.Movie,
                description = Cs3OpenMedia.attribution,
                year = 2008,
            ))
        } else emptyList()

    override suspend fun load(data: String): CloudStreamLoadItem {
        require(data == Cs3OpenMedia.contentId)
        return CloudStreamLoadItem(
            providerId = id,
            data = data,
            name = Cs3OpenMedia.title,
            type = CloudStreamTvType.Movie,
            description = Cs3OpenMedia.attribution,
            year = 2008,
        )
    }

    override suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource> {
        require(data == Cs3OpenMedia.contentId)
        return listOf(Cs3OpenMedia.source)
    }
}
