package com.movime.hub.model

enum class MovimeBottomTab(val label: String) {
    HOME("Home"),
    LIBRARY("Library"),
    NOTES("Notes"),
    SETTINGS("Settings")
}

enum class SearchFilterType(val label: String) {
    ALL("All"),
    ANIME("Anime"),
    MOVIES("Movies"),
    SERIES("Web-Series")
}

data class AppUpdateInfo(
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "v1.0.0",
    val apkUrl: String = "",
    val releaseNotes: String = "",
    val forceUpdate: Boolean = false
)

data class ScraperDomainInfo(
    val name: String,
    val key: String,
    val url: String,
    val isLive: Boolean = true
)

data class MediaNoteItem(
    val id: String,
    val mediaTitle: String,
    val mediaType: String = "Anime", // Anime, Movie, Web-Series
    val episodeOrTimestamp: String = "",
    val noteBody: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

enum class ScreenFitOption(val label: String) {
    FIT("Fit"),
    ZOOM("Zoom"),
    STRETCH("Stretch")
}

data class AppSettingsState(
    val defaultQuality: String = "720p",
    val preferredDubLanguage: String = "Hindi",
    val autoPlayNextEpisode: Boolean = true,
    val defaultScreenFit: ScreenFitOption = ScreenFitOption.FIT,
    val wifiOnlyDownloads: Boolean = false,
    val useDohIpv4: Boolean = true,
    val dohMode: String = "cloudflare"
)
