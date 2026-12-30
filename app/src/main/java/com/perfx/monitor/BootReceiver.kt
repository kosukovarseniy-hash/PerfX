package com.perfx.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.perfx.monitor.data.Prefs
import com.perfx.monitor.overlay.OverlayService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!Settings.canDrawOverlays(context)) return
        if (Prefs.getEnabledAppPackages().isEmpty()) return

        // Если включён AccessibilityService, Android поднимет его сам — OverlayService пока не нужен
        if (PerfAccessibilityService.isEnabledInSettings(context)) return

        runCatching {
            OverlayService.sendAction(context, OverlayService.ACTION_START_SERVICE)
        }
    }
}