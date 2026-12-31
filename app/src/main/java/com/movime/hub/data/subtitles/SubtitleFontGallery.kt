package com.movime.hub.data.subtitles

import android.content.Context
import android.graphics.Typeface
import com.movime.hub.data.anime.AnimeStreamResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class SubtitleFontOption(
    val id: String,
    val displayName: String,
    val previewSample: String,
    val assetPath: String? = null,
    val downloadUrl: String? = null,
    val isBangla: Boolean = false
)

/**
 * Curated 7-font gallery for Subtitle Studio:
 * - Includes the user's bundled GitHub Bangla font (`Li Jashir Abhyuday Unicode.ttf`)
 *   for instant offline Bengali subtitle rendering.
 * - Includes 5 stylish display/cinema fonts fetched on-demand and cached locally.
 */
object SubtitleFontGallery {

    val options: List<SubtitleFontOption> = listOf(
        SubtitleFontOption(
            id = "default",
            displayName = "Default",
            previewSample = "Aa Bb",
            assetPath = null,
            downloadUrl = null
        ),
        SubtitleFontOption(
            id = "li_jashir_bangla",
            displayName = "Li Jashir (বাংলা)",
            previewSample = "বাংলা Aa",
            assetPath = "fonts/li_jashir_abhyuday.ttf",
            isBangla = true
        ),
        SubtitleFontOption(
            id = "bebas_neue",
            displayName = "Bebas Neue",
            previewSample = "CINEMA",
            downloadUrl = "https://github.com/google/fonts/raw/main/ofl/bebasneue/BebasNeue-Regular.ttf"
        ),
        SubtitleFontOption(
            id = "cinzel",
            displayName = "Cinzel",
            previewSample = "Classic",
            downloadUrl = "https://github.com/google/fonts/raw/main/ofl/cinzel/Cinzel%5Bwght%5D.ttf"
        ),
        SubtitleFontOption(
            id = "poppins",
            displayName = "Poppins",
            previewSample = "Modern",
            downloadUrl = "https://github.com/google/fonts/raw/main/ofl/poppins/Poppins-SemiBold.ttf"
        ),
        SubtitleFontOption(
            id = "bangers",
            displayName = "Bangers",
            previewSample = "ANIME!",
            downloadUrl = "https://github.com/google/fonts/raw/main/ofl/bangers/Bangers-Regular.ttf"
        ),
        SubtitleFontOption(
            id = "playfair",
            displayName = "Playfair",
            previewSample = "Drama",
            downloadUrl = "https://github.com/google/fonts/raw/main/ofl/playfairdisplay/PlayfairDisplay%5Bwght%5D.ttf"
        )
    )

    private val memoryCache = ConcurrentHashMap<String, Typeface>()

    fun getCachedTypeface(context: Context, fontId: String): Typeface? {
        if (fontId == "default") return Typeface.DEFAULT
        memoryCache[fontId]?.let { return it }
        val option = options.firstOrNull { it.id == fontId } ?: return Typeface.DEFAULT
        option.assetPath?.let { path ->
            return runCatching {
                Typeface.createFromAsset(context.assets, path).also { memoryCache[fontId] = it }
            }.getOrNull()
        }
        val file = fontCacheFile(context, fontId)
        if (file.exists() && file.length() > 8_000L) {
            return runCatching {
                Typeface.createFromFile(file).also { memoryCache[fontId] = it }
            }.getOrNull()
        }
        return null
    }

    suspend fun loadOrDownloadTypeface(context: Context, fontId: String): Typeface =
        withContext(Dispatchers.IO) {
            getCachedTypeface(context, fontId)?.let { return@withContext it }
            val option = options.firstOrNull { it.id == fontId } ?: return@withContext Typeface.DEFAULT
            val url = option.downloadUrl ?: return@withContext Typeface.DEFAULT
            val targetFile = fontCacheFile(context, fontId)
            runCatching {
                targetFile.parentFile?.mkdirs()
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
                    .get()
                    .build()
                AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext Typeface.DEFAULT
                    val bytes = resp.body?.bytes() ?: return@withContext Typeface.DEFAULT
                    if (bytes.size < 8_000) return@withContext Typeface.DEFAULT
                    targetFile.writeBytes(bytes)
                }
                Typeface.createFromFile(targetFile).also { memoryCache[fontId] = it }
            }.getOrDefault(Typeface.DEFAULT)
        }

    private fun fontCacheFile(context: Context, fontId: String): File {
        val dir = File(context.filesDir, "subtitle_fonts")
        return File(dir, "$fontId.ttf")
    }
}
