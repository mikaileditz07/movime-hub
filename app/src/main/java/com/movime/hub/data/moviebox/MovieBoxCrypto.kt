package com.movime.hub.data.moviebox

import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import java.util.TreeMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/**
 * Cryptographic header signing (`x-client-token`, `x-tr-signature`, `x-client-build`,
 * `x-client-info`, `x-forwarded-for`) ported directly from MovieBox-Tui (`crypto.rs`).
 */
object MovieBoxCrypto {

    private val DEFAULT_SECRET_BYTES: ByteArray = intArrayOf(
        0xef, 0xa8, 0x91, 0x97, 0x4e, 0xec, 0xd3, 0x14, 0x8d, 0xf6,
        0x3a, 0xa6, 0x11, 0x60, 0x2d, 0xef, 0xd1, 0x01, 0x25, 0x9b,
        0xa5, 0x21, 0x02, 0x2c, 0x57, 0xae, 0x05, 0x66, 0xbd, 0x8e
    ).map { it.toByte() }.toByteArray()

    private const val SIGNATURE_BODY_MAX_BYTES = 102_400

    private const val STOCK_CERT_SHA256 =
        "03d4b741632d136bc23e2de4c6adcdb7712f1980b619c183221801730bbd0410"
    private const val BUILD_TAG_SALT = "oneroom"
    private const val BUILD_TAG_INFO_KEY = "X-Client-Build"

    private val ANDROID_VERSIONS = listOf(
        "9" to "PQ3A.190605.03081104",
        "10" to "QP1A.191005.007.A3",
        "11" to "RP1A.200720.011",
        "12" to "S1B.220414.015",
        "13" to "TQ2A.230405.003"
    )

    private val REDMI_DEVICES = listOf(
        "23078RKD5C" to "Redmi",
        "2201117TY" to "Redmi",
        "2201117TG" to "Redmi",
        "22101316G" to "Redmi",
        "21121210G" to "Redmi",
        "M2012K11AG" to "Redmi",
        "M2007J20CG" to "Redmi"
    )

    private val VERSION_CODES = listOf(50020117, 50020118, 50020119, 50020120, 50020121)
    private val NETWORK_TYPES = listOf("NETWORK_WIFI", "NETWORK_MOBILE")
    private val TIMEZONES = listOf(
        "Asia/Kolkata",
        "Asia/Shanghai",
        "Asia/Tokyo",
        "America/New_York",
        "Europe/London"
    )

    private val SPOOFED_IP_PREFIXES = listOf(
        "103.241", "49.36", "117.195", "106.198", "122.162",
        "157.32", "182.70", "103.58", "27.60", "59.90"
    )

    private fun md5HexBytes(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append("%02x".format(Locale.US, b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun buildTagStamp(tsMs: Long, randPart: Int): String {
        val sec = tsMs / 1000L
        val ms = tsMs % 1000L
        return "$sec${"%03d".format(Locale.US, ms)}000$randPart"
    }

    fun buildTagForCert(tsMs: Long, randPart: Int, certSha256Hex: String): String {
        val stamp = buildTagStamp(tsMs, randPart)
        val hash = md5HexBytes("$certSha256Hex$BUILD_TAG_SALT$stamp".toByteArray(Charsets.UTF_8))
        return "$stamp.$hash"
    }

    fun generateXClientBuild(tsMs: Long): String {
        val randPart = Random.nextInt(0, 1000)
        return buildTagForCert(tsMs, randPart, STOCK_CERT_SHA256)
    }

    private fun clientInfoWithBuildTag(clientInfo: String, tag: String): String {
        return runCatching {
            val json = JSONObject(clientInfo)
            json.put(BUILD_TAG_INFO_KEY, tag)
            json.toString()
        }.getOrDefault(clientInfo)
    }

    fun generateXClientToken(ts: Long): String {
        val tsStr = ts.toString()
        val reversedTs = tsStr.reversed()
        val hashVal = md5HexBytes(reversedTs.toByteArray(Charsets.UTF_8))
        return "$tsStr,$hashVal"
    }

    fun sortedQueryString(url: String): String {
        val parsed = runCatching { URI(url) }.getOrNull() ?: return ""
        val rawQuery = parsed.rawQuery?.takeIf { it.isNotEmpty() } ?: return ""

        val params = TreeMap<String, MutableList<String>>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            val rawK = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            val rawV = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
            val k = runCatching { URLDecoder.decode(rawK, "UTF-8") }.getOrDefault(rawK)
            val v = runCatching { URLDecoder.decode(rawV, "UTF-8") }.getOrDefault(rawV)
            params.getOrPut(k) { mutableListOf() }.add(v)
        }

        if (params.isEmpty()) return ""
        val parts = ArrayList<String>()
        for ((key, values) in params) {
            for (valStr in values) {
                parts.add("$key=$valStr")
            }
        }
        return parts.joinToString("&")
    }

    fun buildCanonicalString(
        method: String,
        accept: String?,
        contentType: String?,
        url: String,
        body: String?,
        timestampMs: Long
    ): String {
        val parsed = runCatching { URI(url) }.getOrNull()
        val canonicalUrl = if (parsed != null) {
            val path = parsed.rawPath.orEmpty().ifEmpty { "/" }
            val query = sortedQueryString(url)
            if (query.isEmpty()) path else "$path?$query"
        } else {
            url
        }

        val bodyBytes = body?.toByteArray(Charsets.UTF_8)
        val (bodyHash, bodyLength) = if (bodyBytes != null) {
            val len = bodyBytes.size
            val truncated = if (len > SIGNATURE_BODY_MAX_BYTES) {
                bodyBytes.copyOfRange(0, SIGNATURE_BODY_MAX_BYTES)
            } else {
                bodyBytes
            }
            md5HexBytes(truncated) to len.toString()
        } else {
            "" to ""
        }

        return buildString {
            append(method.uppercase(Locale.US)).append('\n')
            append(accept.orEmpty()).append('\n')
            append(contentType.orEmpty()).append('\n')
            append(bodyLength).append('\n')
            append(timestampMs).append('\n')
            append(bodyHash).append('\n')
            append(canonicalUrl)
        }
    }

    fun generateXTrSignature(
        method: String,
        accept: String?,
        contentType: String?,
        url: String,
        body: String?,
        timestampMs: Long
    ): String {
        val canonical = buildCanonicalString(method, accept, contentType, url, body, timestampMs)
        return try {
            val mac = Mac.getInstance("HmacMD5")
            mac.init(SecretKeySpec(DEFAULT_SECRET_BYTES, "HmacMD5"))
            val sigBytes = mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
            val sigB64 = Base64.encodeToString(sigBytes, Base64.NO_WRAP)
            "$timestampMs|2|$sigB64"
        } catch (_: Exception) {
            "$timestampMs|2|"
        }
    }

    fun buildSignedHeaders(
        method: String,
        url: String,
        body: String?,
        authToken: String?,
        userAgent: String,
        clientInfo: String,
        spoofedIp: String
    ): Map<String, String> {
        val ts = System.currentTimeMillis()
        val accept = "application/json"
        val hasBody = body != null || method.equals("POST", ignoreCase = true)
        val contentType = if (hasBody) "application/json" else null

        val clientToken = generateXClientToken(ts)
        val signature = generateXTrSignature(method, accept, contentType, url, body, ts)
        val buildTag = generateXClientBuild(ts)
        val taggedClientInfo = clientInfoWithBuildTag(clientInfo, buildTag)

        val headers = LinkedHashMap<String, String>(12)
        headers["User-Agent"] = userAgent
        headers["Accept"] = accept
        if (contentType != null) {
            headers["Content-Type"] = contentType
        }
        headers["x-client-token"] = clientToken
        headers["x-tr-signature"] = signature
        headers["x-client-build"] = buildTag
        headers["x-client-info"] = taggedClientInfo
        headers["x-client-status"] = "0"
        headers["x-forwarded-for"] = spoofedIp
        if (!authToken.isNullOrBlank()) {
            headers["Authorization"] = "Bearer $authToken"
        }
        return headers
    }

    fun generateClientInfoAndUa(): Pair<String, String> {
        val android = ANDROID_VERSIONS[Random.nextInt(ANDROID_VERSIONS.size)]
        val device = REDMI_DEVICES[Random.nextInt(REDMI_DEVICES.size)]
        val versionCode = VERSION_CODES[Random.nextInt(VERSION_CODES.size)]
        val network = NETWORK_TYPES[Random.nextInt(NETWORK_TYPES.size)]
        val timezone = TIMEZONES[Random.nextInt(TIMEZONES.size)]
        val gaid = randomUuid()
        val deviceId = randomHex(32)

        val userAgent =
            "com.community.oneroom/$versionCode (Linux; U; Android ${android.first}; en_US; ${device.first}; Build/${android.second}; Cronet/135.0.7012.3)"

        val clientInfo = JSONObject().apply {
            put("package_name", "com.community.oneroom")
            put("version_name", "4.0.01.0813.03")
            put("version_code", versionCode)
            put("os", "android")
            put("os_version", android.first)
            put("install_ch", "ps")
            put("device_id", deviceId)
            put("install_store", "ps")
            put("gaid", gaid)
            put("brand", device.second)
            put("model", device.first)
            put("system_language", "en")
            put("net", network)
            put("region", "US")
            put("timezone", timezone)
            put("sp_code", "40401")
            put("X-Play-Mode", "2")
        }.toString()

        return userAgent to clientInfo
    }

    fun randomSpoofedIp(): String {
        val prefix = SPOOFED_IP_PREFIXES[Random.nextInt(SPOOFED_IP_PREFIXES.size)]
        val c = Random.nextInt(1, 254)
        val d = Random.nextInt(1, 254)
        return "$prefix.$c.$d"
    }

    private fun randomHex(len: Int): String {
        val chars = "0123456789abcdef"
        return buildString(len) {
            repeat(len) { append(chars[Random.nextInt(16)]) }
        }
    }

    private fun randomUuid(): String {
        return "${randomHex(8)}-${randomHex(4)}-${randomHex(4)}-${randomHex(4)}-${randomHex(12)}"
    }
}
