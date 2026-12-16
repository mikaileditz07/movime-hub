package com.movime.hub

import android.app.Application
import android.content.Context
import com.movime.hub.data.anime.MovimeStreamResolverPolicy
import com.movime.hub.data.local.MovimeLocalStore

/**
 * Application entry point for Movime Hub (`com.movime.hub`).
 * Replaces legacy `RadioApp.appContext` with zero Firebase dependencies.
 */
class MovimeApp : Application() {
    companion object {
        @Volatile
        var appContext: Context? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        val settings = MovimeLocalStore.getInstance(applicationContext).settings.value
        MovimeStreamResolverPolicy.isDohEnabled = settings.enableDohIpv4Dns
    }
}
