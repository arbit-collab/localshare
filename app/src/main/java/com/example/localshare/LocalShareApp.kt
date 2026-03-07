package com.example.localshare

import android.app.Application
import com.example.localshare.service.AppVisibilityTracker

class LocalShareApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        AppVisibilityTracker.register(this)
        container = AppContainer(this)
    }
}
