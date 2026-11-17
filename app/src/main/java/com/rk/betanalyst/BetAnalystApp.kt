package com.rk.betanalyst

import android.app.Application
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.work.Notifications

class BetAnalystApp : Application(), coil.ImageLoaderFactory {
    /** One image loader for team badges: SVG crests decoded (only files from the allowed crest host reach the decoder), 50 MB disk cache in the app's own cache folder (no permission needed). */
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        .okHttpClient { com.rk.betanalyst.v2.BadgeUrls.client() } // https only, allowed host on every redirect hop, 1 MB cap
        .components { add(coil.decode.SvgDecoder.Factory()) }
        .diskCache { coil.disk.DiskCache.Builder().directory(cacheDir.resolve("team_badges")).maxSizeBytes(50L * 1024 * 1024).build() }
        .crossfade(true)
        .build()

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifications.createChannels(this)
        container.scheduler.scheduleSettlementCheck()
    }
}
