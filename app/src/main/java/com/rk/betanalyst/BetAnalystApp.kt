package com.rk.betanalyst

import android.app.Application
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.work.Notifications

class BetAnalystApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifications.createChannels(this)
        container.scheduler.scheduleSettlementCheck()
    }
}
