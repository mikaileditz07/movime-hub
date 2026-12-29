package com.movime.hub.data.moviebox

import android.util.Base64
import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamQualityVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Native Kotlin implementation of MovieBox's Play V2 encrypted API
 * (`officialmoviebox.com` / `/wefeed-h5api-bff/play/crypto/session` + `/subject/play/v2`)
 * using hardware-accelerated ECDH P-256 + HKDF-SHA256 + HMAC-SHA256 + AES-256-GCM.
 */
object MovieBoxPlayV2Client {
    const val DEFAULT_BASE_URL = "https://officialmoviebox.com"
    private const val PLAY_V2_VERSION = 1
    private const val SIGN_VERSION = "1"
    private const val SESSION_PATH = "/wefeed-h5api-bff/play/crypto/session"
    private const val PLAY_V2_PATH = "/wefeed-h5api-bff/subject/play/v2"
    private const val COUNTRY_PATH = "/wefeed-h5api-bff/country-code"
    private const val SEARCH_PATH = "/wefeed-h5api-bff/subject/search"
    private const val DETAIL_PATH = "/wefeed-h5api-bff/detail"
    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val JSON_MEDIA_TYPE = "application/json".toMediaType()
    private val rng = SecureRandom()

    private data class PlaySession(
        val kid: String,
        val site: String,
        val expiresAtSec: Long,
        val serverTimeOffsetMs: Long,
        val aesKey: ByteArray,
        val signKey: ByteArray
    )

    private val sessions = ConcurrentHashMap<String, PlaySession>()
    @Volatile
    private var cachedGuestToken: String = ""

    private fun b64uEncode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun b64uDecode(str: String): ByteArray {
        val clean = str.trim().trimEnd('=')
        return Base64.decode(clean, Base64.URL_SAFE or Base64.NO_WRAP)
    }

    private fun toFixed32(n: BigInteger): ByteArray {
        val raw = n.toByteArray()
        val out = ByteArray(32)
        if (raw.size == 32) return raw
        if (raw.size > 32) {
            System.arraycopy(raw, raw.size - 32, out, 0, 32)
        } else {
            System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, outLen: Int): ByteArray {
        val realSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(realSalt, ikm)
        val out = ByteArrayOutputStream()
        var prev = ByteArray(0)
        var counter = 1
        while (out.size() < outLen) {
            val buf = ByteArrayOutputStream()
            buf.write(prev)
            buf.write(info)
            buf.write(counter++)
            prev = hmacSha256(prk, buf.toByteArray())
            out.write(prev)
        }
        return out.toByteArray().copyOf(outLen)
    }

    private fun u32be(value: Int): ByteArray =
        ByteBuffer.allocate(4).putInt(value).array()

    private fun writeLenPrefixed(out: ByteArrayOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        out.write(u32be(b.size))
        out.write(b)
    }

    private fun buildSignPayload(
        entries: List<Pair<String, String>>,
        kid: String,
        requestId: String,
        timestamp: String
    ): ByteArray {
        val sorted = entries.sortedBy { it.first }
        val out = ByteArrayOutputStream()
        out.write("wefeed-play-sign-v1".toByteArray(Charsets.UTF_8))
        out.write(u32be(sorted.size))
        for ((k, v) in sorted) {
            writeLenPrefixed(out, k)
            writeLenPrefixed(out, v)
        }
        writeLenPrefixed(out, kid)
        writeLenPrefixed(out, requestId)
        writeLenPrefixed(out, SIGN_VERSION)
        writeLenPrefixed(out, timestamp)
        return out.toByteArray()
    }

    private fun buildFingerprint(pageUrl: String): String {
        val payload = JSONObject().apply {
            put("v", 1)
            put("d", JSONObject().apply {
                put("t", "Asia/Kolkata")
                put("l", JSONArray().put("en-US"))
            })
            put("e", JSONObject().apply {
                put("c", "u"); put("g", "u"); put("h", "u"); put("m", "u")
                put("s", "u"); put("a", "u"); put("p", "u"); put("w", "u")
            })
            put("url", pageUrl)
            put("pId", "ssr-movieboxId")
        }
        return b64uEncode(payload.toString().toByteArray(Charsets.UTF_8))
    }

    private fun negotiateSession(baseUrl: String, referer: String): PlaySession? {
        return runCatching {
            val kpg = KeyPairGenerator.getInstance("EC")
            kpg.initialize(ECGenParameterSpec("secp256r1"), rng)
            val kp = kpg.generateKeyPair()
            val pub = kp.public as ECPublicKey
            val rawPub = ByteArray(65)
            rawPub[0] = 0x04
            System.arraycopy(toFixed32(pub.w.affineX), 0, rawPub, 1, 32)
            System.arraycopy(toFixed32(pub.w.affineY), 0, rawPub, 33, 32)

            val bodyJson = JSONObject().apply {
                put("v", PLAY_V2_VERSION)
                put("client_public_key", b64uEncode(rawPub))
            }.toString()

            val req = Request.Builder()
                .url("$baseUrl$SESSION_PATH")
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", DEFAULT_UA)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("Origin", baseUrl)
                .header("Referer", referer)
                .header("Cookie", "token=")
                .header("x-client-info", """{"timezone":"Asia/Kolkata"}""")
                .header("x-source", "")
                .header("X-Request-Lang", "en")
                .build()

            val respJson = AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val text = resp.body?.string().orEmpty()
                if (!text.trimStart().startsWith("{")) return null
                JSONObject(text)
            }
            if (respJson.optInt("code", -1) != 0) return null
            val cr = respJson.optJSONObject("crypto") ?: return null
            if (cr.optString("status") != "ok") return null

            val kid = cr.optString("kid")
            val site = cr.optString("site")
            val salt = b64uDecode(cr.optString("salt"))
            val serverPubBytes = b64uDecode(cr.optString("server_public_key"))
            if (serverPubBytes.size < 65) return null

            val sx = BigInteger(1, serverPubBytes.copyOfRange(1, 33))
            val sy = BigInteger(1, serverPubBytes.copyOfRange(33, 65))
            val serverPubSpec = ECPublicKeySpec(ECPoint(sx, sy), pub.params)
            val serverPub = KeyFactory.getInstance("EC").generatePublic(serverPubSpec)

            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(kp.private)
            ka.doPhase(serverPub, true)
            val shared = ka.generateSecret()

            val aesInfo = JSONArray().apply {
                put("wefeed-play"); put(PLAY_V2_VERSION); put(kid); put(site)
            }.toString().toByteArray(Charsets.UTF_8)
            val signInfo = JSONArray().apply {
                put("wefeed-play-sign"); put(PLAY_V2_VERSION); put(kid); put(site)
            }.toString().toByteArray(Charsets.UTF_8)

            val serverTime = cr.optLong("server_time", respJson.optLong("server_time", System.currentTimeMillis() / 1000L))
            val expiresAt = cr.optLong("expires_at", serverTime + 600L)

            PlaySession(
                kid = kid,
                site = site,
                expiresAtSec = expiresAt,
                serverTimeOffsetMs = serverTime * 1000L - System.currentTimeMillis(),
                aesKey = hkdfSha256(shared, salt, aesInfo, 32),
                signKey = hkdfSha256(shared, salt, signInfo, 32)
            )
        }.getOrNull()
    }

    private fun getSession(baseUrl: String, referer: String, forceRefresh: Boolean): PlaySession? {
        val cleanBase = baseUrl.trimEnd('/')
        if (!forceRefresh) {
            sessions[cleanBase]?.let { existing ->
                val nowAdj = System.currentTimeMillis() + existing.serverTimeOffsetMs
                if (existing.expiresAtSec * 1000L > nowAdj + 10_000L) return existing
            }
        }
        return negotiateSession(cleanBase, referer)?.also { sessions[cleanBase] = it }
    }

    private fun ensureGuestToken(baseUrl: String, forceRefresh: Boolean = false): String {
        if (!forceRefresh && cachedGuestToken.isNotBlank()) return cachedGuestToken
        return runCatching {
            val req = Request.Builder()
                .url("$baseUrl$COUNTRY_PATH")
                .get()
                .header("User-Agent", DEFAULT_UA)
                .header("Referer", "$baseUrl/")
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                val xUser = resp.header("x-user").orEmpty()
                val tokenFromXUser = if (xUser.startsWith("{")) {
                    runCatching { JSONObject(xUser).optString("token", "") }.getOrDefault("")
                } else ""
                val tokenFromCookie = resp.headers("set-cookie").firstNotNullOfOrNull { sc ->
                    Regex("""(?:^|[;\s])token=([^;\s]+)""").find(sc)?.groupValues?.getOrNull(1)
                }.orEmpty()
                val finalToken = tokenFromXUser.ifBlank { tokenFromCookie }
                if (finalToken.isNotBlank()) cachedGuestToken = finalToken
                finalToken
            }
        }.getOrDefault("")
    }

    private fun searchDetailPath(baseUrl: String, query: String, targetSubjectId: String): String {
        for (attempt in 0..1) {
            val token = ensureGuestToken(baseUrl, forceRefresh = attempt == 1)
            if (token.isBlank()) break
            val payload = JSONObject().apply {
                put("keyword", query)
                put("page", 1)
                put("perPage", 10)
                put("subjectType", 0)
            }.toString()
            val items = runCatching {
                val req = Request.Builder()
                    .url("$baseUrl$SEARCH_PATH")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("User-Agent", DEFAULT_UA)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .header("Origin", baseUrl)
                    .header("Referer", "$baseUrl/")
                    .header("Authorization", "Bearer $token")
                    .header("Cookie", "token=$token")
                    .header("X-Client-Info", """{"timezone":"Asia/Kolkata"}""")
                    .header("X-Request-Lang", "en")
                    .build()
                AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful || !text.trimStart().startsWith("{")) return@use null
                    val root = JSONObject(text)
                    if (root.optInt("code", -1) != 0) return@use null
                    root.optJSONObject("data")?.optJSONArray("items")
                }
            }.getOrNull()
            if (items != null) {
                var fallbackPath = ""
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val dp = obj.optString("detailPath", "").trim()
                    if (dp.isBlank()) continue
                    if (targetSubjectId.isNotBlank() && obj.optString("subjectId") == targetSubjectId) {
                        return dp
                    }
                    if (fallbackPath.isBlank()) fallbackPath = dp
                }
                if (fallbackPath.isNotBlank()) return fallbackPath
            }
            cachedGuestToken = ""
        }
        return ""
    }

    private fun fetchPlayV2Json(
        baseUrl: String,
        params: List<Pair<String, String>>,
        refererUrl: String
    ): JSONObject? {
        val entries = params + ("streamSignType" to "1")
        val qs = entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val playUrl = "$baseUrl$PLAY_V2_PATH?$qs"

        for (attempt in 0..1) {
            val sess = getSession(baseUrl, refererUrl, forceRefresh = attempt == 1) ?: return null
            val rndBytes = ByteArray(16).also { rng.nextBytes(it) }
            val requestId = b64uEncode(rndBytes)
            val timestamp = ((System.currentTimeMillis() + sess.serverTimeOffsetMs) / 1000L).toString()
            val signPayload = buildSignPayload(entries, sess.kid, requestId, timestamp)
            val signature = b64uEncode(hmacSha256(sess.signKey, signPayload))

            val req = Request.Builder()
                .url(playUrl)
                .get()
                .header("User-Agent", DEFAULT_UA)
                .header("Accept", "application/json")
                .header("Cookie", "token=")
                .header("Origin", baseUrl)
                .header("Referer", refererUrl)
                .header("x-client-info", """{"timezone":"Asia/Kolkata"}""")
                .header("x-source", "")
                .header("X-Request-Lang", "en")
                .header("X-Play-Fingerprint", buildFingerprint(refererUrl))
                .header("X-Play-Key-Id", sess.kid)
                .header("X-Play-Request-Id", requestId)
                .header("X-Play-Sign-Version", SIGN_VERSION)
                .header("X-Play-Timestamp", timestamp)
                .header("X-Play-Signature", signature)
                .build()

            val body = runCatching {
                AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!text.trimStart().startsWith("{")) return@use null
                    JSONObject(text)
                }
            }.getOrNull() ?: return null

            val reason = body.optString("reason", body.optString("message", ""))
            if (attempt == 0 && (reason == "KEY_MISSING" || reason == "KEY_EXPIRED_OR_NOT_FOUND" || reason == "IP_MISMATCH")) {
                sessions.remove(baseUrl.trimEnd('/'))
                continue
            }
            if (body.optInt("code", -1) != 0) return null

            val enc = body.optJSONObject("data") ?: return body
            val ivStr = enc.optString("iv", "")
            val ctStr = enc.optString("ciphertext", "")
            if (ivStr.isNotBlank() && ctStr.isNotBlank()) {
                return runCatching {
                    val iv = b64uDecode(ivStr)
                    val ct = b64uDecode(ctStr)
                    val aad = JSONArray().apply {
                        put(PLAY_V2_VERSION); put(sess.kid); put(sess.site); put(requestId)
                    }.toString().toByteArray(Charsets.UTF_8)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(sess.aesKey, "AES"), GCMParameterSpec(128, iv))
                    cipher.updateAAD(aad)
                    val plain = cipher.doFinal(ct)
                    JSONObject().put("code", 0).put("data", JSONObject(String(plain, Charsets.UTF_8)))
                }.getOrNull()
            }
            return body
        }
        return null
    }

    /**
     * Fetches encrypted Play V2 streams (`1080P` / `720P` / `480P` / HLS / DASH) from `officialmoviebox.com`.
     */
    suspend fun fetchQualityVariants(
        subjectId: String,
        detailPathHint: String,
        titleHint: String,
        season: Int,
        episode: Int,
        languageLabel: String = "Original Audio",
        baseUrl: String = DEFAULT_BASE_URL
    ): List<AnimeStreamQualityVariant> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trimEnd('/')
        var dp = detailPathHint.trim()
        if (dp.isBlank() && titleHint.isNotBlank()) {
            dp = searchDetailPath(cleanBase, titleHint, subjectId)
        }
        if (dp.isBlank()) return@withContext emptyList()

        val isSeries = season > 0 && episode > 0
        val watchReferer = buildString {
            append("$cleanBase/movies/$dp?id=${URLEncoder.encode(subjectId, "UTF-8")}&type=/movie/detail")
            if (isSeries) append("&detailSe=$season&detailEp=$episode")
            append("&lang=en")
        }

        val params = buildList {
            add("subjectId" to subjectId)
            add("detailPath" to dp)
            if (isSeries) {
                add("se" to season.toString())
                add("ep" to episode.toString())
            }
        }

        val json = fetchPlayV2Json(cleanBase, params, watchReferer) ?: return@withContext emptyList()
        val data = json.optJSONObject("data") ?: return@withContext emptyList()

        val variants = mutableListOf<Pair<AnimeStreamQualityVariant, Int>>()
        val seenUrls = HashSet<String>()

        fun collectArray(arr: JSONArray?, forceHls: Boolean) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("vipLocked", false)) continue
                val url = obj.optString("url", "").trim()
                if (!url.startsWith("http", ignoreCase = true) || !seenUrls.add(url)) continue
                val duration = obj.optInt("duration", 0)
                // Skip MovieBox's 23s deprecation notice clip
                if (duration in 1..30 && url.contains("macdn.aoneroom.com/other/", ignoreCase = true)) continue

                val fmt = obj.optString("format", "").uppercase(Locale.US)
                val isHls = forceHls || url.contains(".m3u8", ignoreCase = true) || fmt == "HLS" || fmt == "M3U8"
                val rawRes = obj.optString("resolutions", obj.optString("resolution", ""))
                val resNum = rawRes.split(",").lastOrNull()?.filter { it.isDigit() }?.toIntOrNull() ?: 0
                val label = when {
                    resNum >= 2160 -> "4K"
                    resNum > 0 -> "${resNum}P"
                    isHls -> "AUTO"
                    else -> "HD"
                }

                val hdrs = LinkedHashMap<String, String>()
                hdrs["User-Agent"] = DEFAULT_UA
                hdrs["Referer"] = "$cleanBase/"
                hdrs["Origin"] = cleanBase
                val signKey = obj.optString("signHeaderKey", "").trim()
                val signCookie = obj.optString("signCookie", "").trim()
                if (signKey.isNotBlank() && signCookie.isNotBlank()) {
                    hdrs[signKey] = signCookie
                }

                val sizeBytes = when {
                    obj.optLong("size", 0L) > 0L -> obj.optLong("size", 0L)
                    obj.optLong("sizeBytes", 0L) > 0L -> obj.optLong("sizeBytes", 0L)
                    else -> obj.optString("size", "").trim().toLongOrNull() ?: 0L
                }
                val streamFormat = when {
                    isHls -> "HLS"
                    fmt.isNotBlank() -> fmt
                    else -> "MP4"
                }
                val hasSubs = obj.optBoolean("hasCaption", false) ||
                    data.optBoolean("hasResource", false) ||
                    data.optJSONArray("captions")?.let { it.length() > 0 } == true

                variants.add(
                    AnimeStreamQualityVariant(
                        label = label,
                        url = url,
                        headers = hdrs,
                        language = languageLabel.ifBlank { "Original Audio" },
                        isHls = isHls,
                        sizeBytes = sizeBytes,
                        format = streamFormat,
                        hasSubtitles = hasSubs
                    ) to duration
                )
            }
        }

        collectArray(data.optJSONArray("streams"), forceHls = false)
        collectArray(data.optJSONArray("hls"), forceHls = true)
        collectArray(data.optJSONArray("dash"), forceHls = false)

        if (!isSeries) {
            val nonClip = variants.filter { (_, dur) -> dur <= 0 || dur > 2700 }
            if (nonClip.isNotEmpty()) {
                return@withContext nonClip.map { it.first }
            }
        }
        variants.map { it.first }
    }
}
