package com.nuvio.app.features.cloudstream

/** Metadata only. The catalog never downloads or executes a plugin package. */
class CloudStreamCatalogHttpException(val status: Int) : Exception("HTTP $status loading CS3 metadata")

data class CloudStreamCatalogResponse(val finalUrl: String, val body: String)
data class CloudStreamCatalog(
    val repository: CloudStreamRepositoryManifest,
    val plugins: List<CloudStreamPluginMetadata>,
)

/** A fetcher supplies the final URL so relative links work after a short-link redirect. */
class CloudStreamCatalogLoader(
    private val fetch: suspend (String) -> CloudStreamCatalogResponse,
) {
    suspend fun load(rawUrl: String): CloudStreamCatalog {
        val normalized = normalizeCloudStreamRepositoryUrl(rawUrl)
        val explicit = rawUrl.trim().substringBefore('#')
        // A genuine redirect URL must be fetched verbatim; appending /repo.json
        // to a short link before following it can cause a spurious HTTP 404.
        val firstUrl = explicit.takeIf {
            it.startsWith("https://") && !it.startsWith("https://github.com/", ignoreCase = true) &&
                !it.startsWith("https://cs.repo/?")
        } ?: normalized
        val response = try {
            fetch(firstUrl)
        } catch (error: CloudStreamCatalogHttpException) {
            if (error.status != 404 || firstUrl == normalized) throw error
            fetch(normalized)
        }
        val manifest = CloudStreamRepositoryParser.parseRepository(response.finalUrl, response.body)
        require(manifest.pluginListUrls.size <= 32) { "Too many plugin lists" }
        val lists = manifest.pluginListUrls.map { listUrl ->
            val list = fetch(listUrl)
            CloudStreamRepositoryParser.parsePluginList(manifest.sourceUrl, list.finalUrl, list.body)
        }
        return CloudStreamCatalog(manifest, CloudStreamRepositoryParser.mergePluginLists(lists))
    }
}
