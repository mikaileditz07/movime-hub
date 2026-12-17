package com.movime.hub.data.moviebox

import android.content.Context
import android.util.Base64
import com.movime.hub.MovimeHubApp
import org.json.JSONObject

/**
 * MovieBox visitor JWT session & SharedPreferences persistence
 * ported from MovieBox-Tui (`session.rs`).
 */
data class MovieBoxSession(
    val token: String,
    val userId: String? = null,
    val expiresAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis() / 1000L
) {
    fun isValid(): Boolean {
        if (token.trim().isEmpty()) return false
        val nowSec = System.currentTimeMillis() / 1000L
        return if (expiresAt != null) {
            nowSec + 60L < expiresAt
        } else {
            nowSec < createdAt + 7L * 24L * 3600L
        }
    }

    companion object {
        fun fromTokenAndPayload(token: String, explicitUid: String?): MovieBoxSession {
            val (jwtUid, jwtExp) = parseJwtClaims(token)
            val uid = explicitUid?.takeIf { it.isNotBlank() } ?: jwtUid
            return MovieBoxSession(
                token = token,
                userId = uid,
                expiresAt = jwtExp,
                createdAt = System.currentTimeMillis() / 1000L
            )
        }

        fun parseJwtClaims(token: String): Pair<String?, Long?> {
            val parts = token.split('.')
            val payloadB64 = parts.getOrNull(1) ?: return null to null
            val bytes = decodeBase64Flexible(payloadB64) ?: return null to null
            val json = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull()
                ?: return null to null

            val uid = extractStringish(json, "userId")
                ?: extractStringish(json, "uid")
                ?: extractStringish(json, "sub")

            val exp = extractLongish(json, "exp")
            return uid to exp
        }

        private fun decodeBase64Flexible(input: String): ByteArray? {
            val clean = input.trim()
            val padLen = (4 - (clean.length % 4)) % 4
            val padded = clean + "=".repeat(padLen)
            return runCatching {
                Base64.decode(clean, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            }.recoverCatching {
                Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP)
            }.recoverCatching {
                Base64.decode(padded, Base64.DEFAULT)
            }.getOrNull()
        }

        private fun extractStringish(json: JSONObject, key: String): String? {
            if (!json.has(key) || json.isNull(key)) return null
            val raw = json.opt(key) ?: return null
            return when (raw) {
                is String -> raw.takeIf { it.isNotBlank() }
                is Number -> raw.toString()
                else -> null
            }
        }

        private fun extractLongish(json: JSONObject, key: String): Long? {
            if (!json.has(key) || json.isNull(key)) return null
            val raw = json.opt(key) ?: return null
            return when (raw) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull()
                else -> null
            }
        }
    }
}

object MovieBoxSessionStore {
    private const val PREFS_NAME = "moviebox_session_prefs"
    private const val KEY_SESSION_JSON = "session_json_v1"
    private const val TTL_SECONDS = 30L * 24L * 3600L

    fun loadPersistedSession(): MovieBoxSession? {
        val ctx = MovimeHubApp.appContext ?: return null
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SESSION_JSON, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val savedAt = obj.optLong("savedAt", 0L)
            val nowSec = System.currentTimeMillis() / 1000L
            if (savedAt > 0L && nowSec - savedAt > TTL_SECONDS) {
                return@runCatching null
            }
            val token = obj.optString("token", "")
            if (token.isBlank()) return@runCatching null
            val userId = obj.optString("userId", "").takeIf { it.isNotBlank() }
            val expiresAt = if (obj.has("expiresAt") && !obj.isNull("expiresAt")) {
                obj.optLong("expiresAt")
            } else {
                null
            }
            val createdAt = obj.optLong("createdAt", nowSec)
            MovieBoxSession(
                token = token,
                userId = userId,
                expiresAt = expiresAt,
                createdAt = createdAt
            )
        }.getOrNull()
    }

    fun saveSession(session: MovieBoxSession) {
        val ctx = MovimeHubApp.appContext ?: return
        runCatching {
            val obj = JSONObject().apply {
                put("token", session.token)
                put("userId", session.userId ?: JSONObject.NULL)
                put("expiresAt", session.expiresAt ?: JSONObject.NULL)
                put("createdAt", session.createdAt)
                put("savedAt", System.currentTimeMillis() / 1000L)
            }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SESSION_JSON, obj.toString())
                .apply()
        }
    }

    fun clearPersistedSession() {
        val ctx = MovimeHubApp.appContext ?: return
        runCatching {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_SESSION_JSON)
                .apply()
        }
    }
}
