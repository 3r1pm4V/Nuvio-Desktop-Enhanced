package com.nuvio.app.features.cloudstream

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Explicit metadata reads only; no Android DEX or downloaded code is loaded. */
object DesktopCloudStreamCatalog {
    private const val maxBytes = 4 * 1024 * 1024
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
    private val loader = CloudStreamCatalogLoader(::fetch)

    suspend fun load(url: String): CloudStreamCatalog = loader.load(url)

    private suspend fun fetch(url: String): CloudStreamCatalogResponse = withContext(Dispatchers.IO) {
        val uri = URI.create(url)
        require(uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.userInfo == null) {
            "Repository URL must use HTTPS without embedded credentials"
        }
        val response = client.send(
            HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json, text/plain, */*")
                .GET().build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        response.body().use { stream ->
            if (response.statusCode() !in 200..299) throw CloudStreamCatalogHttpException(response.statusCode())
            require(response.uri().scheme.equals("https", ignoreCase = true)) { "Insecure repository redirect" }
            val bytes = stream.readNBytes(maxBytes + 1)
            require(bytes.size <= maxBytes) { "CS3 metadata exceeds 4 MiB" }
            CloudStreamCatalogResponse(response.uri().toString(), bytes.toString(Charsets.UTF_8))
        }
    }
}
