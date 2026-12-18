package com.nuvio.app.features.cloudstream

import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Downloads only a user-confirmed package; metadata refresh never executes code. */
internal object DesktopCs3CatalogInstaller {
    private const val maxBytes = 32 * 1024 * 1024
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private fun allowed(uri: URI): URI {
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
            "Plugin package URL must use HTTPS without credentials."
        }
        return uri
    }
    fun displayOrigin(metadata: CloudStreamPluginMetadata): String =
        allowed(URI(metadata.packageUrl)).host

    suspend fun prepare(repo: CatalogRepoRow, row: CatalogPluginRow): CloudStreamPluginMetadata {
        val current = DesktopCloudStreamCatalog.load(repo.requestedUrl)
        require(current.repository.sourceUrl == repo.sourceUrl)
        val metadata = current.plugins.singleOrNull { it.id.value == row.id && it.version == row.version }
            ?: error("Plugin changed; refresh the repository and try again.")
        require(metadata.status.canInstall) { "Plugin is marked unavailable." }
        displayOrigin(metadata)
        return metadata
    }

    suspend fun install(metadata: CloudStreamPluginMetadata, expectedScope: String): Int = withContext(Dispatchers.IO) {
        val directory = Files.createTempDirectory("nuvio-cs3-install-").toFile()
        try {
            val bytes = download(metadata.packageUrl)
            require(metadata.fileHash?.matches(bytes) != false) { "Plugin SHA-256 mismatch." }
            val inspection = CloudStreamPackageInspector.inspect(bytes)
            require(inspection.containsDex && inspection.containsManifest) { "Invalid CS3 package." }
            val file = File(directory, "plugin.cs3").apply { writeBytes(bytes) }
            SkyCs3Registry.install(file, metadata.id.storageKey, metadata.version, expectedScope)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun download(url: String): ByteArray {
        var uri = allowed(URI(url))
        repeat(6) {
            val request = Request.Builder().url(uri.toString()).header("Accept", "application/octet-stream, */*").build()
            client.newCall(request).execute().use { response ->
                if (response.code in setOf(301, 302, 303, 307, 308)) {
                    val location = response.header("Location") ?: error("Missing redirect location.")
                    uri = allowed(uri.resolve(location))
                } else {
                    require(response.isSuccessful) { "Plugin download HTTP ${response.code}." }
                    val body = requireNotNull(response.body)
                    require(body.contentLength() <= maxBytes) { "Plugin exceeds 32 MiB." }
                    return body.byteStream().use { it.readNBytes(maxBytes + 1) }.also { bytes ->
                        require(bytes.isNotEmpty() && bytes.size <= maxBytes) { "Invalid plugin size." }
                    }
                }
            }
        }
        error("Too many redirects.")
    }
}
