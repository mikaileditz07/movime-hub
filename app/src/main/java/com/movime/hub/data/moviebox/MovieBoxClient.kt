package com.movime.hub.data.moviebox

import com.movime.hub.data.anime.AnimeStreamResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Resilient host-rotating OkHttp client with visitor JWT session lifecycle
 * ported from MovieBox-Tui (`client.rs`).
 */
class MovieBoxClient {

    companion object {
        private val HOST_POOL = listOf(
            "https://api6.aoneroom.com",
            "https://api5.aoneroom.com",
            "https://api4.aoneroom.com",
            "https://api4sg.aoneroom.com",
            "https://api3.aoneroom.com",
            "https://api6sg.aoneroom.com",
            "https://api.inmoviebox.com"
        )

        private val RETRY_STATUS_CODES = setOf(406, 407, 429, 500, 502, 503, 504)
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }

    // Inherit Movime Hub's DoH/IPv4 DNS resolver while disabling redirects per Rust client.rs
    private val httpClient: OkHttpClient by lazy {
        AnimeStreamResolver.ipv4HttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    private val sessionLock = Any()
    @Volatile
    private var cachedSession: MovieBoxSession? = null
    private val initMutex = Mutex()
    private val activeBaseIdx = AtomicInteger(0)

    private val identity: Pair<String, String> by lazy { MovieBoxCrypto.generateClientInfoAndUa() }
    val userAgent: String get() = identity.first
    private val clientInfo: String get() = identity.second
    private val spoofedIp: String by lazy { MovieBoxCrypto.randomSpoofedIp() }

    suspend fun init() {
        ensureSession()
    }

    suspend fun ensureSession(): String {
        synchronized(sessionLock) {
            val s = cachedSession
            if (s != null && s.isValid()) return s.token
        }

        MovieBoxSessionStore.loadPersistedSession()?.let { persisted ->
            if (persisted.isValid()) {
                synchronized(sessionLock) {
                    cachedSession = persisted
                }
                return persisted.token
            }
        }

        return initMutex.withLock {
            synchronized(sessionLock) {
                val s = cachedSession
                if (s != null && s.isValid()) return@withLock s.token
            }
            val fresh = fetchFreshSession()
            synchronized(sessionLock) {
                cachedSession = fresh
            }
            MovieBoxSessionStore.saveSession(fresh)
            fresh.token
        }
    }

    private suspend fun fetchFreshSession(): MovieBoxSession {
        val path = "/wefeed-mobile-bff/user-api/visitor-login"
        val res = requestHosts("POST", path, "{}", null)
        val obj = res as? JSONObject ?: throw MovieBoxException.MissingToken
        val token = obj.optString("token", "").trim()
        if (token.isEmpty()) throw MovieBoxException.MissingToken

        val explicitUid = extractUid(obj)
        return MovieBoxSession.fromTokenAndPayload(token, explicitUid)
    }

    fun invalidateSession() {
        synchronized(sessionLock) {
            cachedSession = null
        }
        MovieBoxSessionStore.clearPersistedSession()
    }

    private fun invalidateIfMatches(sentToken: String) {
        var cleared = false
        synchronized(sessionLock) {
            if (cachedSession?.token == sentToken) {
                cachedSession = null
                cleared = true
            }
        }
        if (cleared) {
            MovieBoxSessionStore.clearPersistedSession()
        }
    }

    private fun absorbXUser(headers: okhttp3.Headers) {
        val xUserStr = headers["x-user"] ?: return
        val json = runCatching { JSONObject(xUserStr) }.getOrNull() ?: return
        val token = json.optString("token", "")
        if (token.isEmpty()) return

        synchronized(sessionLock) {
            if (cachedSession?.token == token) return
        }

        val uid = extractUid(json)
        val newSession = MovieBoxSession.fromTokenAndPayload(token, uid)

        var accepted = false
        synchronized(sessionLock) {
            val currentExp = cachedSession?.expiresAt
            val newExp = newSession.expiresAt
            val isStale = currentExp != null && newExp != null && newExp < currentExp
            if (!isStale) {
                cachedSession = newSession
                accepted = true
            }
        }
        if (accepted) {
            MovieBoxSessionStore.saveSession(newSession)
        }
    }

    private fun extractUid(obj: JSONObject): String? {
        for (key in arrayOf("uid", "userId")) {
            if (obj.has(key) && !obj.isNull(key)) {
                val raw = obj.opt(key)
                when (raw) {
                    is String -> if (raw.isNotBlank()) return raw
                    is Number -> return raw.toString()
                }
            }
        }
        return null
    }

    suspend fun get(pathAndQuery: String): Any {
        return request("GET", pathAndQuery, null)
    }

    suspend fun getObject(pathAndQuery: String): JSONObject {
        val res = get(pathAndQuery)
        return res as? JSONObject
            ?: throw MovieBoxException.Json("Expected JSONObject from $pathAndQuery")
    }

    suspend fun post(pathAndQuery: String, body: JSONObject): Any {
        return request("POST", pathAndQuery, body.toString())
    }

    suspend fun postObject(pathAndQuery: String, body: JSONObject): JSONObject {
        val res = post(pathAndQuery, body)
        return res as? JSONObject
            ?: throw MovieBoxException.Json("Expected JSONObject from $pathAndQuery")
    }

    private suspend fun request(method: String, pathAndQuery: String, body: String?): Any {
        val token = ensureSession()
        return try {
            requestHosts(method, pathAndQuery, body, token)
        } catch (e: MovieBoxException.ApiStatus) {
            if (e.code == 401 || e.code == 403) {
                invalidateIfMatches(token)
                val freshToken = ensureSession()
                requestHosts(method, pathAndQuery, body, freshToken)
            } else {
                throw e
            }
        }
    }

    private suspend fun requestHosts(
        method: String,
        pathAndQuery: String,
        body: String?,
        authToken: String?
    ): Any = withContext(Dispatchers.IO) {
        val startIdx = activeBaseIdx.get()
        var backoffMs = 50L

        val maxAttempts = minOf(3, HOST_POOL.size)
        for (i in 0 until maxAttempts) {
            if (i > 0) {
                delay(backoffMs)
                backoffMs = 50L
            }
            val idx = (startIdx + i) % HOST_POOL.size
            val base = HOST_POOL[idx]
            val url = "$base$pathAndQuery"

            val signedHeaders = MovieBoxCrypto.buildSignedHeaders(
                method = method,
                url = url,
                body = body,
                authToken = authToken,
                userAgent = userAgent,
                clientInfo = clientInfo,
                spoofedIp = spoofedIp
            )

            val reqBuilder = Request.Builder().url(url)
            signedHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
            if (method.equals("POST", ignoreCase = true)) {
                val reqBody = (body ?: "{}").toByteArray(Charsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE)
                reqBuilder.post(reqBody)
            } else {
                reqBuilder.get()
            }

            try {
                val parsed = httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    absorbXUser(resp.headers)
                    val status = resp.code

                    if (status in 300..399) {
                        activeBaseIdx.set((idx + 1) % HOST_POOL.size)
                        return@use null
                    }

                    if (RETRY_STATUS_CODES.contains(status)) {
                        activeBaseIdx.set((idx + 1) % HOST_POOL.size)
                        if (status == 429) {
                            val retrySec = resp.header("Retry-After")?.trim()?.toLongOrNull()
                            backoffMs = if (retrySec != null) (retrySec * 1000L).coerceAtMost(3000L) else 400L
                        }
                        return@use null
                    }

                    activeBaseIdx.set(idx)
                    parseResponse(resp)
                }
                if (parsed != null) {
                    return@withContext parsed
                }
            } catch (e: MovieBoxException.ApiStatus) {
                throw e
            } catch (_: MovieBoxException) {
                continue
            } catch (_: Exception) {
                activeBaseIdx.set((idx + 1) % HOST_POOL.size)
                continue
            }
        }

        throw MovieBoxException.HostsExhausted
    }

    private fun parseResponse(resp: Response): Any {
        val status = resp.code
        if (status !in 200..299) {
            throw MovieBoxException.ApiStatus(status)
        }
        val body = resp.body ?: throw MovieBoxException.HostsExhausted
        val rawText = runCatching {
            val bytes = body.bytes()
            if (bytes.size > 16 * 1024 * 1024) {
                throw MovieBoxException.HostsExhausted
            }
            String(bytes, Charsets.UTF_8)
        }.getOrElse {
            throw MovieBoxException.HostsExhausted
        }

        val parsed = runCatching { JSONTokener(rawText).nextValue() }
            .getOrElse { e -> throw MovieBoxException.Json(e.message ?: "JSON parse error") }

        if (parsed is JSONObject && parsed.has("data") && !parsed.isNull("data")) {
            return parsed.opt("data") ?: parsed
        }
        return when (parsed) {
            is JSONObject, is JSONArray -> parsed
            else -> throw MovieBoxException.Json("Unexpected JSON root")
        }
    }
}
