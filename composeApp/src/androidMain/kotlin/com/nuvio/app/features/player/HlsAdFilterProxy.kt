package com.nuvio.app.features.player

import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual object HlsAdFilterProxy {
    private const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 3_500
    private const val READ_TIMEOUT_MS = 3_500
    private const val MAX_ENTRIES = 64

    private data class Entry(
        val remoteUrl: String,
        val headers: Map<String, String>,
        @Volatile var cachedBody: ByteArray? = null,
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    private val entryOrder = ArrayDeque<String>()
    private val lock = Any()
    @Volatile private var port: Int = -1
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "nuvio-hls-ad-filter").apply { isDaemon = true }
    }

    actual suspend fun resolvePlaybackUrl(
        url: String,
        streamType: String?,
        requestHeaders: Map<String, String>,
    ): String {
        val isHls = streamType.equals("hls", ignoreCase = true) ||
            url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
        if (!isHls || !url.startsWith("https://", ignoreCase = true)) return url
        return withContext(Dispatchers.IO) {
            runCatching {
                val (finalUrl, body) = fetchText(url, requestHeaders) ?: return@runCatching url
                if (HlsDiscontinuityAdFilter.isMasterPlaylist(body)) {
                    val serverPort = ensureServerStarted()
                    val rewritten = HlsDiscontinuityAdFilter.rewriteMasterPlaylist(body, finalUrl) { absUrl ->
                        if (absUrl.startsWith("https://", ignoreCase = true)) {
                            val id = registerEntry(absUrl, requestHeaders, cached = null)
                            "http://127.0.0.1:$serverPort/hls/$id.m3u8"
                        } else {
                            absUrl
                        }
                    }
                    val masterBytes = rewritten.toByteArray(StandardCharsets.UTF_8)
                    val masterId = registerEntry(finalUrl, requestHeaders, masterBytes)
                    "http://127.0.0.1:$serverPort/hls/$masterId.m3u8"
                } else {
                    val filtered = HlsDiscontinuityAdFilter.filterMediaPlaylist(body, finalUrl)
                        ?: return@runCatching url
                    val serverPort = ensureServerStarted()
                    val cached = if (body.contains("#EXT-X-ENDLIST")) {
                        filtered.toByteArray(StandardCharsets.UTF_8)
                    } else null
                    val id = registerEntry(finalUrl, requestHeaders, cached)
                    "http://127.0.0.1:$serverPort/hls/$id.m3u8"
                }
            }.getOrDefault(url)
        }
    }

    private fun registerEntry(remoteUrl: String, headers: Map<String, String>, cached: ByteArray?): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        synchronized(lock) {
            entries[id] = Entry(remoteUrl, headers, cached)
            entryOrder.addLast(id)
            while (entryOrder.size > MAX_ENTRIES) {
                val oldest = entryOrder.removeFirst()
                entries.remove(oldest)
            }
        }
        return id
    }

    private fun touchEntry(id: String): Entry? = synchronized(lock) {
        val entry = entries[id] ?: return@synchronized null
        entryOrder.remove(id)
        entryOrder.addLast(id)
        entry
    }

    actual fun clear() {
        synchronized(lock) {
            entries.clear()
            entryOrder.clear()
        }
    }

    private fun ensureServerStarted(): Int {
        if (port > 0) return port
        synchronized(lock) {
            if (port > 0) return port
            val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            port = server.localPort
            executor.execute {
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: continue
                    executor.execute { handleClient(socket) }
                }
            }
            return port
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))
            val requestLine = reader.readLine() ?: return
            // Drain incoming request headers before writing response.
            while (true) {
                val h = reader.readLine() ?: break
                if (h.isEmpty()) break
            }
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0)?.uppercase() ?: return
            val out = client.getOutputStream()
            if (method != "GET" && method != "HEAD") {
                out.write("HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                return
            }
            val path = parts.getOrNull(1)?.substringBefore('?') ?: return
            val id = path.removePrefix("/hls/").removeSuffix(".m3u8")
            val entry = touchEntry(id)
            if (entry == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                return
            }
            val bytes = entry.cachedBody ?: runCatching {
                val (finalUrl, raw) = fetchText(entry.remoteUrl, entry.headers) ?: return@runCatching null
                val bodyText = if (HlsDiscontinuityAdFilter.isMasterPlaylist(raw)) {
                    HlsDiscontinuityAdFilter.rewriteMasterPlaylist(raw, finalUrl) { absUrl ->
                        if (absUrl.startsWith("https://", ignoreCase = true)) {
                            val childId = registerEntry(absUrl, entry.headers, cached = null)
                            "http://127.0.0.1:$port/hls/$childId.m3u8"
                        } else absUrl
                    }
                } else {
                    HlsDiscontinuityAdFilter.filterMediaPlaylist(raw, finalUrl)
                        ?: HlsDiscontinuityAdFilter.resolveAllMediaUrls(raw, finalUrl)
                }
                bodyText.toByteArray(StandardCharsets.UTF_8).also {
                    if (raw.contains("#EXT-X-ENDLIST")) entry.cachedBody = it
                }
            }.getOrNull()
            if (bytes == null) {
                out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                return
            }
            val header = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/vnd.apple.mpegurl; charset=utf-8\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(StandardCharsets.US_ASCII))
            if (method == "GET") out.write(bytes)
            out.flush()
        }
    }

    private fun fetchText(url: String, headers: Map<String, String>): Pair<String, String>? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.apple.mpegurl, */*")
            headers.forEach { (k, v) ->
                if (!k.equals("Host", ignoreCase = true) && !k.equals("Range", ignoreCase = true)) {
                    setRequestProperty(k, v)
                }
            }
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val finalUrl = conn.url?.toString() ?: url
            if (!finalUrl.startsWith("https://", ignoreCase = true)) return null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_PLAYLIST_BYTES) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            finalUrl to bytes.toString(StandardCharsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }
}
