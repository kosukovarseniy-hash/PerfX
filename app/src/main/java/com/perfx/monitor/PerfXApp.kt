package com.perfx.monitor

import android.app.Application
import com.google.android.material.color.DynamicColors
import com.perfx.monitor.data.Prefs

class PerfXApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}