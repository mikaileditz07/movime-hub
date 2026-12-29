package com.movime.hub

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.data.settings.AppSettingsRepository

class MovimeHubApp : Application(), ImageLoaderFactory {

    companion object {
        @Volatile
        var appContext: Context? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        val settings = AppSettingsRepository.getInstance(applicationContext).settings.value
        AnimeStreamResolver.setDohEnabled(settings.useDohIpv4)
        com.movime.hub.data.providers.JsProviderManager.getInstance(applicationContext).startSilentSync()
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient(AnimeStreamResolver.ipv4HttpClient)
            .crossfade(true)
            .build()
    }
}
