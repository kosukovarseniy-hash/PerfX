package com.perfx.monitor

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.perfx.monitor.data.Prefs
import com.perfx.monitor.overlay.OverlayService

class PerfAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        fun isEnabledInSettings(context: Context): Boolean {
            val expected = ComponentName(context, PerfAccessibilityService::class.java).flattenToString()
            val expectedShort = ComponentName(context, PerfAccessibilityService::class.java).flattenToShortString()
            val raw = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return raw.split(':').any { it.equals(expected, true) || it.equals(expectedShort, true) }
        }
    }

    private val activityCache = HashMap<String, HashMap<String, Boolean>>(32)
    private var cachedCount = 0

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        activityCache.clear()
        cachedCount = 0
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString().orEmpty()
        val cls = event.className?.toString().orEmpty()
        if (pkg.isEmpty() || cls.isEmpty() || pkg == packageName) return

        if (!isRealActivity(pkg, cls)) return

        val isTarget = pkg in Prefs.getEnabledAppPackages()
        if (!isTarget && !event.isFullScreen) return

        if (!isTarget && !OverlayService.isServiceRunning) return
        if (isTarget && OverlayService.isWidgetVisible && OverlayService.currentShownPackage == pkg) return
        if (!Settings.canDrawOverlays(this)) return

        runCatching {
            OverlayService.sendForegroundPackage(this, pkg)
        }
    }

    private fun isRealActivity(pkg: String, cls: String): Boolean {
        val byPkg = activityCache[pkg]
        if (byPkg != null) {
            byPkg[cls]?.let { return it }
        }

        val ok = runCatching {
            packageManager.getActivityInfo(ComponentName(pkg, cls), 0)
            true
        }.getOrDefault(false)

        if (cachedCount > 500) {
            activityCache.clear()
            cachedCount = 0
        }
        val targetMap = activityCache.getOrPut(pkg) { HashMap(8) }
        if (targetMap.put(cls, ok) == null) cachedCount++
        return ok
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        isRunning = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }
}