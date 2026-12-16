package com.movime.hub.data.anime

import java.util.Locale

/**
 * Runtime policy helper for `AnimeStreamResolver` in package `com.movime.hub.data.anime`:
 * - Tracks `isDohEnabled` toggled from Settings.
 * - Allows `HDHub4uScraper` to resolve `playdrive`, `hubcloud`, `hubdrive`, `pixeldrain`, and `fsl`
 *   into direct `.mkv`/`.mp4`/`.m3u8` URLs for Movies & Web-Series while filtering anime file-lockers.
 */
object MovimeStreamResolverPolicy {

    @Volatile
    var isDohEnabled: Boolean = true

    private val HDHUB_ALLOWED_MOVIE_HOSTS = listOf(
        "playdrive.", "hubcloud.", "hubdrive.", "pixeldrain.", "fsl.", "gadgetsweb.", "hblinks."
    )

    private val ANIME_BLOCKED_FILE_LOCKERS = listOf(
        "vikingfile.", "gdflix.", "filepress.", "gdtot.", "hubcloud.",
        "katdrive.", "driveleech.", "driveseed.", "pixeldrain.", "mega.nz",
        "mega.co.nz", "1fichier.", "gofile.io", "mediafire.com", "terabox.",
        "workupload.", "send.cm", "drop.download", "usersdrive.", "hexupload.",
        "clicknupload.", "bowfile.", "filebee.", "fastdl.", "bollyflix",
        "dlbeta.", "dl.rare", "t.me/", "telegram."
    )

    fun isHdHubAllowedHost(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return HDHUB_ALLOWED_MOVIE_HOSTS.any { lower.contains(it) }
    }

    fun isNonStreamableFileHost(url: String, isHdHubSource: Boolean = false): Boolean {
        val lower = url.lowercase(Locale.US)
        if (isHdHubSource && isHdHubAllowedHost(lower)) {
            return false
        }
        return ANIME_BLOCKED_FILE_LOCKERS.any { lower.contains(it) }
    }
}
