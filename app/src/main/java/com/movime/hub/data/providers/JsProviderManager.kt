package com.movime.hub.data.providers

import android.content.Context
import com.movime.hub.data.anime.AnimeStreamResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Internal manager that silently syncs and caches manifest metadata, domain mappings,
 * and script bundles into internal app storage (`context.filesDir/providers/`).
 * Never exposed to any user-facing screen or setting.
 */
class JsProviderManager private constructor(context: Context) {

    companion object {
        private const val MANIFEST_URL =
            "https://raw.githubusercontent.com/mikailjamader786-star/Moviehub-Provider/main/repo.json"
        private const val URLS_URL =
            "https://raw.githubusercontent.com/mikailjamader786-star/Moviehub-Provider/main/urls.json"

        private const val CACHE_DIR_NAME = "providers"
        private const val MANIFEST_FILE = "repo.json"
        private const val URLS_FILE = "urls.json"
        private const val META_FILE = "sync_meta.json"

        private const val SYNC_INTERVAL_MS = 3L * 60L * 60L * 1000L // 3 hours
        private const val INITIAL_RETRY_MS = 10L * 60L * 1000L // 10 minutes on cold offline start

        @Volatile
        private var instance: JsProviderManager? = null

        fun getInstance(context: Context): JsProviderManager {
            return instance ?: synchronized(this) {
                instance ?: JsProviderManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private val cacheDir: File = File(context.filesDir, CACHE_DIR_NAME).apply {
        if (!exists()) mkdirs()
    }

    private val syncHttpClient = AnimeStreamResolver.ipv4HttpClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    @Volatile
    private var periodicSyncJob: Job? = null

    @Volatile
    private var manifest: JsProviderManifest? = null

    private val domainsById = ConcurrentHashMap<String, JsDomainEntry>()
    private val scriptsById = ConcurrentHashMap<String, String>()
    private val cachedVersionsById = ConcurrentHashMap<String, String>()

    init {
        loadCacheIntoMemory()
    }

    /**
     * Loads any existing cached files immediately and launches a silent periodic background sync.
     */
    fun startSilentSync() {
        if (periodicSyncJob?.isActive == true) return
        periodicSyncJob = scope.launch {
            var synced = syncNow(force = false)
            while (isActive) {
                delay(if (synced || scriptsById.isNotEmpty()) SYNC_INTERVAL_MS else INITIAL_RETRY_MS)
                synced = syncNow(force = true)
            }
        }
    }

    data class ProviderSummary(
        val id: String,
        val name: String,
        val version: String,
        val type: String,
        val isReady: Boolean
    )

    data class ProviderHealthResult(
        val ok: Boolean,
        val elapsedMs: Long,
        val itemCount: Int,
        val message: String
    )

    private val prefs = context.applicationContext.getSharedPreferences("movime_engine_prefs", Context.MODE_PRIVATE)

    fun isSetupCompleted(): Boolean {
        if (prefs.getBoolean("providers_setup_done", false)) return true
        return manifest?.providers.orEmpty().isNotEmpty() && scriptsById.isNotEmpty()
    }

    fun markSetupCompleted() {
        prefs.edit().putBoolean("providers_setup_done", true).apply()
    }

    fun getProviderSummaries(): List<ProviderSummary> {
        val currentManifest = manifest ?: return emptyList()
        return currentManifest.providers
            .filter { !it.nsfw }
            .map { entry ->
                val diskFile = File(cacheDir, scriptFileName(entry.id))
                val ready = scriptsById.containsKey(entry.id) || (diskFile.exists() && diskFile.length() > 64L)
                ProviderSummary(
                    id = entry.id,
                    name = entry.name,
                    version = entry.version.ifBlank { "1.0" },
                    type = entry.type.trim().lowercase(Locale.US),
                    isReady = ready
                )
            }
    }

    suspend fun testProviderHealth(providerId: String): ProviderHealthResult = withContext(Dispatchers.IO) {
        val loaded = getActiveProviders(null).firstOrNull { it.entry.id.equals(providerId, ignoreCase = true) }
            ?: return@withContext ProviderHealthResult(
                ok = false,
                elapsedMs = 0L,
                itemCount = 0,
                message = "Not synced yet"
            )
        val probeQuery = if (loaded.entry.type.equals("anime", ignoreCase = true)) "Naruto" else "Inception"
        val startMs = System.currentTimeMillis()
        val items = runCatching {
            JsCatalogBridge.searchCatalogItems(loaded.entry.id, probeQuery, page = 1)
        }.getOrDefault(emptyList())
        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        if (items.isNotEmpty()) {
            ProviderHealthResult(
                ok = true,
                elapsedMs = elapsed,
                itemCount = items.size,
                message = "Healthy · ${items.size} results"
            )
        } else {
            ProviderHealthResult(
                ok = false,
                elapsedMs = elapsed,
                itemCount = 0,
                message = "No response"
            )
        }
    }

    /**
     * Returns all ready-to-execute providers from memory/disk cache.
     * Optionally filters by content type ("anime" or "movie").
     */
    fun getActiveProviders(typeFilter: String? = null): List<JsLoadedProvider> {
        val currentManifest = manifest ?: return emptyList()
        val filter = typeFilter?.trim()?.lowercase(Locale.US)
        return currentManifest.providers.mapNotNull { entry ->
            if (entry.nsfw) return@mapNotNull null
            if (!filter.isNullOrBlank()) {
                val entryType = entry.type.trim().lowercase(Locale.US)
                val matches = when (filter) {
                    "movie", "series" -> entryType == "movie" || entryType == "series" || entryType == "all"
                    else -> entryType == filter || entryType == "all"
                }
                if (!matches) return@mapNotNull null
            }
            val script = scriptsById[entry.id] ?: readScriptFromDisk(entry.id)?.also {
                scriptsById[entry.id] = it
            } ?: return@mapNotNull null
            if (script.isBlank()) return@mapNotNull null
            val domain = domainsById[entry.id]
            JsLoadedProvider(
                entry = entry,
                baseUrl = domain?.baseUrl.orEmpty(),
                fallbackBaseUrls = domain?.fallbacks.orEmpty(),
                scriptSource = script
            )
        }
    }

    /**
     * Performs a silent refresh of manifest, domain map, and scripts into `filesDir/providers/`.
     * Existing cached files remain intact if network access fails or times out.
     */
    suspend fun syncNow(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val lastSyncMs = readLastSyncTimestampMs()
            val cacheComplete = manifest != null &&
                manifest?.providers.orEmpty().isNotEmpty() &&
                manifest?.providers.orEmpty().all { File(cacheDir, scriptFileName(it.id)).exists() }

            if (!force && cacheComplete && (System.currentTimeMillis() - lastSyncMs) < SYNC_INTERVAL_MS) {
                return@withLock true
            }

            val remoteManifestRaw = fetchText(MANIFEST_URL)
            val remoteUrlsRaw = fetchText(URLS_URL)

            val parsedManifest = remoteManifestRaw?.let { parseManifest(it) }
            val parsedDomains = remoteUrlsRaw?.let { parseDomains(it) }

            if (parsedManifest != null && parsedManifest.providers.isNotEmpty()) {
                writeAtomic(File(cacheDir, MANIFEST_FILE), remoteManifestRaw)
                manifest = parsedManifest
            }

            if (parsedDomains != null && parsedDomains.isNotEmpty()) {
                writeAtomic(File(cacheDir, URLS_FILE), remoteUrlsRaw)
                domainsById.clear()
                domainsById.putAll(parsedDomains)
            }

            val activeManifest = manifest ?: return@withLock false
            var allScriptsReady = true

            coroutineScope {
                activeManifest.providers.map { entry ->
                    async {
                        val file = File(cacheDir, scriptFileName(entry.id))
                        val cachedVer = cachedVersionsById[entry.id]
                        val upToDate = file.exists() && file.length() > 64L && cachedVer == entry.version
                        if (upToDate && !force) {
                            if (!scriptsById.containsKey(entry.id)) {
                                readScriptFromDisk(entry.id)?.let { scriptsById[entry.id] = it }
                            }
                            return@async true
                        }
                        val remoteScript = fetchText(entry.scriptUrl)
                        if (!remoteScript.isNullOrBlank() && remoteScript.contains("provider")) {
                            writeAtomic(file, remoteScript)
                            scriptsById[entry.id] = remoteScript
                            cachedVersionsById[entry.id] = entry.version
                            true
                        } else {
                            // Keep existing cached copy as fallback
                            file.exists() && file.length() > 64L
                        }
                    }
                }.awaitAll().forEach { ok ->
                    if (!ok) allScriptsReady = false
                }
            }

            if (parsedManifest != null || parsedDomains != null || allScriptsReady) {
                writeSyncMeta(System.currentTimeMillis())
            }
            allScriptsReady
        }
    }

    private fun loadCacheIntoMemory() {
        runCatching {
            val manifestFile = File(cacheDir, MANIFEST_FILE)
            if (manifestFile.exists()) {
                parseManifest(manifestFile.readText(Charsets.UTF_8))?.let { manifest = it }
            }
        }
        runCatching {
            val urlsFile = File(cacheDir, URLS_FILE)
            if (urlsFile.exists()) {
                val parsed = parseDomains(urlsFile.readText(Charsets.UTF_8))
                domainsById.putAll(parsed)
            }
        }
        runCatching {
            val metaFile = File(cacheDir, META_FILE)
            if (metaFile.exists()) {
                val root = JSONObject(metaFile.readText(Charsets.UTF_8))
                val vers = root.optJSONObject("versions")
                if (vers != null) {
                    val keys = vers.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = vers.optString(k, "")
                        if (k.isNotBlank() && v.isNotBlank()) cachedVersionsById[k] = v
                    }
                }
            }
        }
        manifest?.providers.orEmpty().forEach { entry ->
            readScriptFromDisk(entry.id)?.let { scriptsById[entry.id] = it }
        }
    }

    private fun readScriptFromDisk(id: String): String? {
        val file = File(cacheDir, scriptFileName(id))
        if (!file.exists() || file.length() == 0L) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    private fun readLastSyncTimestampMs(): Long {
        return runCatching {
            val metaFile = File(cacheDir, META_FILE)
            if (!metaFile.exists()) return 0L
            JSONObject(metaFile.readText(Charsets.UTF_8)).optLong("lastSyncMs", 0L)
        }.getOrDefault(0L)
    }

    private fun writeSyncMeta(timestampMs: Long) {
        runCatching {
            val versions = JSONObject()
            for ((k, v) in cachedVersionsById) {
                versions.put(k, v)
            }
            val root = JSONObject()
                .put("lastSyncMs", timestampMs)
                .put("versions", versions)
            writeAtomic(File(cacheDir, META_FILE), root.toString())
        }
    }

    private fun scriptFileName(id: String): String {
        val safe = id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return "$safe.js"
    }

    private fun writeAtomic(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun fetchText(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
                .header("Cache-Control", "no-cache")
                .build()
            syncHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun parseManifest(raw: String): JsProviderManifest? {
        return runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("providers") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim().ifBlank { id }
                    val version = obj.optString("version").trim()
                    val type = obj.optString("type").trim().ifBlank { "anime" }
                    val lang = obj.optString("lang").trim().ifBlank { "multi" }
                    val nsfw = obj.optBoolean("nsfw", false)
                    val scriptUrl = obj.optString("url").trim()
                    if (id.isNotBlank() && scriptUrl.startsWith("https://", ignoreCase = true)) {
                        add(
                            JsProviderEntry(
                                id = id,
                                name = name,
                                version = version,
                                type = type,
                                lang = lang,
                                nsfw = nsfw,
                                scriptUrl = scriptUrl
                            )
                        )
                    }
                }
            }
            JsProviderManifest(
                name = root.optString("name"),
                version = root.optString("version"),
                providers = list
            )
        }.getOrNull()
    }

    private fun parseDomains(raw: String): Map<String, JsDomainEntry> {
        return runCatching {
            val root = JSONObject(raw)
            val out = LinkedHashMap<String, JsDomainEntry>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next().trim()
                val obj = root.optJSONObject(id) ?: continue
                val baseUrl = obj.optString("url").trim().trimEnd('/')
                val fbArr = obj.optJSONArray("fallbacks") ?: JSONArray()
                val fallbacks = buildList {
                    for (i in 0 until fbArr.length()) {
                        val fb = fbArr.optString(i).trim().trimEnd('/')
                        if (fb.startsWith("http", ignoreCase = true)) add(fb)
                    }
                }
                if (id.isNotBlank() && baseUrl.startsWith("http", ignoreCase = true)) {
                    out[id] = JsDomainEntry(id = id, baseUrl = baseUrl, fallbacks = fallbacks)
                }
            }
            out
        }.getOrDefault(emptyMap())
    }
}
