package com.nuvio.app.features.cloudstream

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.features.profiles.ProfileRepository
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*

@Serializable
internal data class SkyCs3Descriptor(
    val hash: String, val name: String,
    val catalogId: String? = null, val catalogVersion: Int? = null,
) {
    val id get() = "sky-" + sha256Hex(((catalogId ?: hash) + ":" + name).encodeToByteArray()).take(32)
}

private fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.num(key: String) = (get(key) as? JsonPrimitive)?.intOrNull
private fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun JsonObject.headers(): Map<String, String> {
    val headers = linkedMapOf<String, String>()
    val names = mutableSetOf<String>()
    for ((key, value) in (get("headers") as? JsonObject).orEmpty()) {
        val primitive = value as? JsonPrimitive ?: continue
        if (!primitive.isString) continue
        val text = primitive.contentOrNull ?: continue
        val name = key.lowercase()
        if (!key.matches(Regex("[A-Za-z0-9-]{1,80}")) || text.isBlank() || text.length > 8192 ||
            text.any { it.code < 32 && it != '\t' || it.code == 127 } ||
            name in setOf("host", "content-length", "connection", "transfer-encoding")) continue
        // HTTP field names are case insensitive. Never emit two variants of one field.
        if (names.add(name)) headers[key] = text
    }
    return headers
}

/** Preserve explicit source metadata; the separately supplied referer is only a fallback.
 * No synthesized credentials, user-agent or access-control retry is performed here. */
internal fun skyCs3SourceHeaders(link: JsonObject): Map<String, String> {
    val headers = link.headers()
    if (headers.keys.any { it.equals("Referer", ignoreCase = true) }) return headers
    return https(link.str("referer"))?.let { headers + ("Referer" to it) } ?: headers
}
private fun https(value: String?) = value?.takeIf {
    runCatching { URI(it).let { uri -> uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null } }.getOrDefault(false)
}

/** Explicitly trusted plugins only. The separate JVM protects app stability, not OS privileges. */
internal object SkyCs3Registry {
    val providers = MutableStateFlow<List<SkyCs3Descriptor>>(emptyList())
    private val lock = Any()
    @Volatile private var scope: String? = null
    private var child: SkyCs3Process? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val root = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "NuvioEnhanced/cs3-runtime")
    private val hashPattern = Regex("[a-f0-9]{64}")
    private fun currentScope(): String? {
        val user = AuthRepository.state.value as? AuthState.Authenticated ?: return null
        val profile = ProfileRepository.state.value.activeProfile ?: return null
        if (user.userId.isBlank() || (profile.userId.isNotBlank() && profile.userId != user.userId)) return null
        return Cs3HistoryIdentity.scope(user.userId, profile.profileIndex)
    }
    private fun folder(): File {
        val active = currentScope()
        if (scope != active) {
            child?.close()
            child = null
            SkyCs3Payloads.clear()
            scope = active
            providers.value = active?.let { key ->
                runCatching {
                    json.decodeFromString<List<SkyCs3Descriptor>>(File(root, "$key/plugins.json").readText())
                }.getOrDefault(emptyList()).filter {
                    hashPattern.matches(it.hash) && it.name.isNotBlank() && it.name.length <= 120
                }.take(200)
            }.orEmpty()
        }
        return File(root, requireNotNull(active) { "Select an active profile." }).apply { mkdirs() }
    }
    private fun packageFile(dir: File, hash: String) = File(dir, "$hash.cs3")
    private fun persist(dir: File, entries: List<SkyCs3Descriptor>) {
        val target = File(dir, "plugins.json")
        val temp = File(dir, "plugins.tmp")
        temp.writeText(json.encodeToString(entries))
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        providers.value = entries
    }
    suspend fun refresh() = withContext(Dispatchers.IO) { synchronized(lock) { runCatching { folder() }; Unit } }
    fun available(): List<DesktopCs3Provider> =
        if (scope != currentScope()) emptyList() else providers.value.map { SkyCs3Provider(it) }
    fun name(id: String): String? = if (scope == currentScope()) providers.value.firstOrNull { it.id == id }?.name else null
    private fun engine(dir: File): SkyCs3Process {
        val existing = child
        if (existing != null && existing.alive) return existing
        existing?.close()
        return SkyCs3Process(File(dir, "data")).also { child = it }
    }
    fun catalogKey(id: String) = sha256Hex(id.encodeToByteArray())

    suspend fun install(
        file: File, catalogId: String? = null, catalogVersion: Int? = null,
        expectedScope: String? = null,
    ): Int = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val dir = folder()
            val active = scope
            require(expectedScope == null || expectedScope == active) { "Active profile changed." }
            require((catalogId == null) == (catalogVersion == null))
            require(catalogId == null || hashPattern.matches(catalogId))
            require(file.extension.equals("cs3", true) && file.isFile && file.length() in 1..33_554_432)
            val bytes = file.readBytes()
            require(bytes.size <= 33_554_432)
            val hash = sha256Hex(bytes)
            val target = packageFile(dir, hash)
            val previous = providers.value
            if (catalogId == null && previous.any { it.hash == hash && it.catalogId != null }) {
                return@synchronized previous.count { it.hash == hash }
            }
            require(catalogId == null || previous.none { it.hash == hash && it.catalogId != null && it.catalogId != catalogId }) {
                "This package is already associated with a different catalog entry."
            }
            if (catalogId != null && previous.any { it.catalogId == catalogId && it.hash != hash }) {
                child?.close(); child = null
            }
            target.writeBytes(bytes)
            try {
                ZipFile(target).use { zip ->
                    require(zip.getEntry("classes.dex") != null && zip.getEntry("manifest.json") != null)
                }
                val loaded = engine(dir).load(target)
                require(active == currentScope())
                val entries = loaded.rows("providers").mapNotNull {
                    it.str("name")?.trim()?.takeIf { name -> name.isNotBlank() && name.length <= 120 }
                        ?.let { name -> SkyCs3Descriptor(hash, name, catalogId, catalogVersion) }
                }.distinct()
                require(entries.isNotEmpty())
                val merged = (previous.filterNot { it.hash == hash || (catalogId != null && it.catalogId == catalogId) } + entries).distinct()
                require(merged.size <= 200)
                persist(dir, merged)
                if (catalogId != null && previous.any { it.catalogId == catalogId && it.hash != hash }) SkyCs3Payloads.clear()
                previous.map { it.hash }.distinct().filter { old -> merged.none { it.hash == old } }
                    .forEach { old -> packageFile(dir, old).delete() }
                entries.size
            } catch (e: Exception) {
                child?.close(); child = null
                if (providers.value.none { it.hash == hash }) target.delete()
                throw e
            }
        }
    }
    suspend fun remove(descriptor: SkyCs3Descriptor) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val dir = folder()
            require(descriptor in providers.value)
            child?.close(); child = null
            persist(dir, providers.value.filterNot { it.hash == descriptor.hash })
            packageFile(dir, descriptor.hash).delete()
            Unit
        }
    }
    fun call(descriptor: SkyCs3Descriptor, method: String, args: Map<String, String>): JsonObject = synchronized(lock) {
        val dir = folder()
        val active = scope
        require(descriptor in providers.value)
        val file = packageFile(dir, descriptor.hash)
        require(file.length() in 1..33_554_432 && sha256Hex(file.readBytes()) == descriptor.hash)
        val process = engine(dir)
        process.load(file)
        val result = process.call(method, buildJsonObject {
            put("provider", descriptor.name)
            put("plugin", file.absolutePath)
            args.forEach { (key, value) -> put(key, value) }
            if (method == "loadLinks") put("timeoutMs", 30_000)
        })
        require(active == currentScope())
        result
    }
}
private class SkyCs3Process(data: File) {
    private val process: Process
    private val queue = LinkedBlockingQueue<String>(128)
    private val writer: java.io.BufferedWriter
    private val loaded = mutableMapOf<String, JsonObject>()
    private var sequence = 0
    val alive get() = process.isAlive
    init {
        val engine = SkyCs3RuntimeBundle.ensure()
        val java = File(engine, "runtime/bin/java.exe")
        require(java.isFile && File(engine, "engine/engine-jvm.jar").isFile)
        data.mkdirs()
        val builder = ProcessBuilder(java.absolutePath, "-Xmx512m", "-Dfile.encoding=UTF-8", "-cp",
            File(engine, "engine/*").absolutePath, "dev.akash.cs3engine.jvm.MainKt", "--stdio", data.absolutePath)
            .directory(data).redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment().keys.retainAll(setOf("PATH", "Path", "SystemRoot", "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "USERPROFILE", "LOCALAPPDATA", "APPDATA", "COMSPEC"))
        process = builder.start()
        writer = process.outputStream.bufferedWriter(Charsets.UTF_8)
        Thread {
            runCatching {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        if (line.length <= 8_000_000 && !queue.offer(line)) process.destroyForcibly()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }
    fun close() { process.destroyForcibly() }
    fun load(file: File): JsonObject = loaded.getOrPut(file.absolutePath) {
        call("loadPlugin", buildJsonObject { put("path", file.absolutePath) })
    }
    fun call(method: String, params: JsonObject): JsonObject {
        try {
            val id = ++sequence
            writer.write(buildJsonObject { put("id", id); put("method", method); put("params", params) }.toString())
            writer.newLine(); writer.flush()
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(40)
            while (alive && System.nanoTime() < end) {
                val line = queue.poll(250, TimeUnit.MILLISECONDS) ?: continue
                val obj = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: continue
                if (obj.num("id") != id) continue
                return obj["result"] as? JsonObject ?: error("CS3 engine request failed")
            }
            error("CS3 engine timed out or exited")
        } catch (e: Exception) { close(); throw e }
    }
}

private class SkyCs3Provider(private val descriptor: SkyCs3Descriptor) : DesktopCs3Provider {
    override val id = descriptor.id
    // Built-in aliases retain precedence; imported plugins are selected explicitly.
    override val historyAliases = setOf(descriptor.name)
    private fun type(value: String?) = CloudStreamTvType.fromWireValue(value.orEmpty())
    // The source URL is kept in a bounded process-only index; history stores its hash.
    private fun token(raw: String, movie: Boolean = false): String = SkyCs3Payloads.save(id, raw, movie)
    override suspend fun search(query: String) = SkyCs3Registry.call(descriptor, "search", mapOf("query" to query))
        .rows("items").take(100).mapNotNull { item ->
            val url = item.str("url")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = item.str("name") ?: return@mapNotNull null
            val kind = type(item.str("type"))
            if (kind.nuvioType !in setOf("movie", "series")) return@mapNotNull null
            CloudStreamSearchItem(id, token(url), name, kind, posterUrl = https(item.str("posterUrl")), year = item.num("year"))
        }
    override suspend fun load(data: String): CloudStreamLoadItem {
        val url = SkyCs3Payloads.get(id, data, false) ?: error("Search for title again")
        val item = SkyCs3Registry.call(descriptor, "load", mapOf("url" to url))
        val kind = type(item.str("type"))
        require(kind.nuvioType in setOf("movie", "series"))
        if (kind.nuvioType == "movie") {
            SkyCs3Payloads.bind(id, data, requireNotNull(item.str("dataUrl")), true)
        }
        val episodes = item.rows("episodes").take(5000).mapNotNull { episode ->
            val raw = episode.str("data") ?: return@mapNotNull null
            val number = episode.num("episode") ?: return@mapNotNull null
            val season = episode.num("season") ?: 1
            CloudStreamEpisode(token(raw, true), episode.str("name") ?: "Episode $number", season, number)
        }.groupBy { it.season to it.episode }.values.map { it.first() }
        return CloudStreamLoadItem(id, data, requireNotNull(item.str("name")), kind,
            posterUrl = https(item.str("posterUrl")), backgroundUrl = https(item.str("backgroundPosterUrl")),
            description = item.str("plot"), year = item.num("year"), episodes = episodes)
    }
    override suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource> {
        val raw = SkyCs3Payloads.get(id, data, true) ?: error("Search for title again")
        val result = SkyCs3Registry.call(descriptor, "loadLinks", mapOf("data" to raw))
        val subtitles = result.rows("subtitles").take(50).mapNotNull {
            CloudStreamSubtitle(https(it.str("url")) ?: return@mapNotNull null, it.str("lang") ?: "Unknown", headers = it.headers())
        }
        return result.rows("links").take(100).mapNotNull { link ->
            if (link["drm"] != null && link["drm"] != JsonNull) return@mapNotNull null
            val url = https(link.str("url")) ?: return@mapNotNull null
            val kind = link.str("type").orEmpty().lowercase()
            if (kind !in setOf("video", "m3u8", "dash", "hls")) return@mapNotNull null
            val referer = https(link.str("referer"))
            val headers = skyCs3SourceHeaders(link)
            CloudStreamPlaybackSource(link.str("name") ?: descriptor.name, url, link.num("quality"),
                referer, headers, subtitles, isHls = kind in setOf("m3u8", "hls"), isDash = kind == "dash")
        }
    }
}
private object SkyCs3Payloads {
    private val entries = LinkedHashMap<String, String>(128, 0.75f, true)
    private fun key(id: String, token: String, movie: Boolean) = "$id:$token:$movie"
    @Synchronized fun bind(id: String, token: String, raw: String, movie: Boolean) {
        require(raw.length in 1..65536)
        entries[key(id, token, movie)] = raw
        while (entries.size > 6000) entries.remove(entries.keys.first())
    }
    fun save(id: String, raw: String, movie: Boolean): String =
        sha256Hex(raw.encodeToByteArray()).also { bind(id, it, raw, movie) }
    @Synchronized fun get(id: String, token: String, movie: Boolean) = entries[key(id, token, movie)]
    @Synchronized fun clear() = entries.clear()
}
