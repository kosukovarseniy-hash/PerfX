package com.perfx.monitor.overlay

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.system.Os
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import com.perfx.monitor.PerfAccessibilityService
import com.perfx.monitor.R
import com.perfx.monitor.data.LayoutMode
import com.perfx.monitor.data.MetricType
import com.perfx.monitor.data.PingMode
import com.perfx.monitor.data.PrefChange
import com.perfx.monitor.data.Prefs
import com.perfx.monitor.data.TelemetrySnapshot
import com.perfx.monitor.telemetry.PingMonitor
import com.perfx.monitor.telemetry.ShizukuController
import com.perfx.monitor.telemetry.TelemetryUserService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.roundToInt

class OverlayService : Service() {

    companion object {
        const val ACTION_START_SERVICE = "com.perfx.monitor.START_SERVICE"
        const val ACTION_SHOW = "com.perfx.monitor.SHOW"
        const val ACTION_HIDE = "com.perfx.monitor.HIDE"
        const val ACTION_TOGGLE = "com.perfx.monitor.TOGGLE"
        const val ACTION_TOGGLE_PIN = "com.perfx.monitor.TOGGLE_PIN"
        const val ACTION_REFRESH_STYLE = "com.perfx.monitor.REFRESH_STYLE"
        const val ACTION_RESET_POSITION = "com.perfx.monitor.RESET_POSITION"
        const val ACTION_FOREGROUND_CHANGED = "com.perfx.monitor.FOREGROUND_CHANGED"
        const val EXTRA_PACKAGE_NAME = "pkg"

        private const val CHANNEL_ID = "perfx_silent_fgs"
        private const val NOTIF_ID = 41
        private const val AUTO_COLLAPSE_DELAY_MS = 10_000L

        @Volatile
        var isWidgetVisible: Boolean = false
            private set

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        var currentShownPackage: String = ""
            private set

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, OverlayService::class.java).setAction(action)
            context.startForegroundService(intent)
        }

        fun sendForegroundPackage(context: Context, pkg: String) {
            val intent = Intent(context, OverlayService::class.java)
                .setAction(ACTION_FOREGROUND_CHANGED)
                .putExtra(EXTRA_PACKAGE_NAME, pkg)
            context.startForegroundService(intent)
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var am: ActivityManager
    private lateinit var usm: UsageStatsManager
    private lateinit var pm: PowerManager
    private lateinit var dm: DisplayManager
    private lateinit var appOps: AppOpsManager
    private lateinit var cm: ConnectivityManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var widgetView: PerfWidgetView? = null
    private var widgetParams: WindowManager.LayoutParams? = null
    private var menuView: QuickMenuPopup? = null

    private var isCollapsed = false
    private var currentLayout = LayoutMode.VERTICAL
    @Volatile private var activePackage: String = ""
    private var manualOverride = false
    private var screenOn = true

    private var batteryReceiverRegistered = false
    private var displayListenerRegistered = false
    private var vpnCallbackRegistered = false
    private var opListenerRegistered = false

    @Volatile private var cachedBatteryTempC = -1
    @Volatile private var cachedRefreshHz = 120
    @Volatile private var vpnActive = false
    @Volatile private var fpsWasRequested = false
    @Volatile private var hasUsagePermCached = false

    private val activeVpnNetworks = HashSet<Network>()
    private var lastUsageQueryMs = 0L
    private var lastKnownFgPkg = ""

    private var telemetryJob: Job? = null
    private var pingJob: Job? = null
    private var watcherJob: Job? = null

    private var latestSnapshot = TelemetrySnapshot()
    private var savedAnchorX = Prefs.DEFAULT_X
    private var savedAnchorY = Prefs.DEFAULT_Y
    private var lastScreenW = 0
    private var lastScreenH = 0
    private var lastWindowW = 0
    private var lastWindowH = 0

    // Кэш последних отправленных в UI значений (чтобы не дёргать mainHandler впустую)
    @Volatile private var lastPostedCpu = Int.MIN_VALUE
    @Volatile private var lastPostedGpu = Int.MIN_VALUE
    @Volatile private var lastPostedSocd = Int.MIN_VALUE
    @Volatile private var lastPostedFps = Int.MIN_VALUE
    @Volatile private var lastPostedBat = Int.MIN_VALUE
    @Volatile private var lastPostedRam = Int.MIN_VALUE
    @Volatile private var lastPostedHz = Int.MIN_VALUE
    @Volatile private var lastPostedPing = Int.MIN_VALUE

    private val directTempBuf = ByteArray(64)
    private var directTempRaf: RandomAccessFile? = null
    private var directTempRafPath: String = ""

    private val autoCollapseRunnable = Runnable {
        if (isWidgetVisible && !isCollapsed && Prefs.autoCollapse && menuView == null) {
            applyCollapseState(true)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY && isWidgetVisible && MetricType.FPS in Prefs.activeMetrics()) {
                updateCachedRefreshRate()
            }
        }
    }

    private val vpnCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            synchronized(activeVpnNetworks) {
                activeVpnNetworks.add(network)
                vpnActive = true
            }
        }

        override fun onLost(network: Network) {
            synchronized(activeVpnNetworks) {
                activeVpnNetworks.remove(network)
                vpnActive = activeVpnNetworks.isNotEmpty()
            }
        }
    }

    private val opChangedListener = AppOpsManager.OnOpChangedListener { op, pkg ->
        if (pkg == packageName && op == AppOpsManager.OPSTR_GET_USAGE_STATS) {
            hasUsagePermCached = checkUsageAccessNow()
        }
    }

    private val prefsListener: (PrefChange) -> Unit = { change ->
        mainHandler.post {
            when (change) {
                PrefChange.APPEARANCE -> widgetView?.applyAppearanceOnly()
                PrefChange.PIN -> applyPinFlags()
                PrefChange.LAYOUT_OR_METRICS -> {
                    val v = widgetView
                    val lp = widgetParams
                    if (isWidgetVisible && v != null && lp != null) {
                        val rule = Prefs.getAppRule(currentAppKey())
                        currentLayout = rule?.layoutMode ?: Prefs.globalLayout
                        val oldPad = v.getHitPadX()
                        v.applyStyleAndRebuild(currentLayout, isCollapsed)
                        val newPad = v.getHitPadX()
                        lp.x -= (newPad - oldPad)
                        syncDynamicSources()
                        syncTelemetryLoops()
                        scheduleClamp(restoreAnchor = true)
                    }
                }
                PrefChange.AUTO_COLLAPSE -> resetAutoCollapse()
                PrefChange.TELEMETRY -> {
                    if (isWidgetVisible && screenOn) {
                        if (Prefs.directThermalState != 1) closeDirectThermalRaf()
                        syncDynamicSources()
                        restartTelemetryLoops()
                    }
                }
                PrefChange.APP_RULES -> {
                    syncWatcherState()
                    maybeStopSelfIfIdle()
                }
                PrefChange.RESET_POSITION -> resetWidgetPositionNow()
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    stopTelemetryLoops()
                    unregisterDynamicSources()
                    stopAppWatcherLoop()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    hasUsagePermCached = checkUsageAccessNow()
                    lastUsageQueryMs = (System.currentTimeMillis() - 5000L).coerceAtLeast(0L)
                    if (isWidgetVisible) {
                        syncDynamicSources()
                        startTelemetryLoops()
                    }
                    syncWatcherState()
                }
            }
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_BATTERY_CHANGED) {
                val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
                if (tenths >= 0) cachedBatteryTempC = (tenths / 10f).roundToInt()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        usm = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        pm = getSystemService(POWER_SERVICE) as PowerManager
        dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
        appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        screenOn = pm.isInteractive

        val (sw, sh) = getPhysicalScreenSize()
        lastScreenW = sw
        lastScreenH = sh

        startMinimalForeground()
        ShizukuController.init()
        Prefs.addChangeListener(prefsListener)

        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
        )

        syncWatcherState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SERVICE -> {
                hasUsagePermCached = checkUsageAccessNow()
                syncWatcherState()
                maybeStopSelfIfIdle()
            }
            ACTION_FOREGROUND_CHANGED -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
                handleForegroundChanged(pkg)
            }
            ACTION_SHOW -> {
                manualOverride = true
                showWidget(forPackage = currentAppKey())
            }
            ACTION_HIDE -> {
                manualOverride = false
                hideWidget()
                maybeStopSelfIfIdle()
            }
            ACTION_TOGGLE -> {
                if (isWidgetVisible) {
                    manualOverride = false
                    hideWidget()
                    maybeStopSelfIfIdle()
                } else {
                    manualOverride = true
                    showWidget(forPackage = currentAppKey())
                }
            }
            ACTION_TOGGLE_PIN -> Prefs.isPinned = !Prefs.isPinned
            ACTION_RESET_POSITION -> resetWidgetPositionNow()
            ACTION_REFRESH_STYLE -> {
                if (isWidgetVisible) {
                    applyPinFlags()
                    widgetView?.applyAppearanceOnly()
                }
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val (sw, sh) = getPhysicalScreenSize()
        lastScreenW = sw
        lastScreenH = sh
        if (isWidgetVisible && MetricType.FPS in Prefs.activeMetrics()) {
            updateCachedRefreshRate()
        }
        scheduleClamp(restoreAnchor = true)
    }

    override fun onDestroy() {
        isServiceRunning = false
        currentShownPackage = ""
        Prefs.removeChangeListener(prefsListener)
        runCatching { unregisterReceiver(screenReceiver) }
        unregisterDynamicSources()
        mainHandler.removeCallbacks(autoCollapseRunnable)
        stopTelemetryLoops()
        stopAppWatcherLoop()
        closeDirectThermalRaf()
        closeQuickMenu()
        removeWidgetView()
        ShizukuController.unbind()
        serviceScope.cancel()
        isWidgetVisible = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun needsShizuku(active: List<MetricType>): Boolean =
        MetricType.CPU in active ||
                MetricType.GPU in active ||
                MetricType.FPS in active ||
                (MetricType.SOCD in active && Prefs.directThermalState != 1)

    // Подписываемся только на те системные источники, которые реально нужны прямо сейчас
    private fun syncDynamicSources() {
        if (!isWidgetVisible || !screenOn) {
            unregisterDynamicSources()
            return
        }
        val active = Prefs.activeMetrics()

        if (MetricType.TEMP in active) registerBatteryReceiver()
        else unregisterBatteryReceiver()

        if (MetricType.FPS in active) registerDisplayListener()
        else unregisterDisplayListener()

        if (MetricType.PING in active && Prefs.pingMode == PingMode.AUTO) registerVpnObserver()
        else unregisterVpnObserver()

        if (needsShizuku(active)) ShizukuController.bind()
    }

    private fun unregisterDynamicSources() {
        unregisterBatteryReceiver()
        unregisterDisplayListener()
        unregisterVpnObserver()
    }

    private fun registerDisplayListener() {
        if (displayListenerRegistered) return
        updateCachedRefreshRate()
        dm.registerDisplayListener(displayListener, mainHandler)
        displayListenerRegistered = true
    }

    private fun unregisterDisplayListener() {
        if (!displayListenerRegistered) return
        runCatching { dm.unregisterDisplayListener(displayListener) }
        displayListenerRegistered = false
    }

    private fun registerVpnObserver() {
        if (vpnCallbackRegistered) return
        vpnActive = runCatching {
            val net = cm.activeNetwork
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }.getOrDefault(false)

        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching {
            cm.registerNetworkCallback(req, vpnCallback)
            vpnCallbackRegistered = true
        }
    }

    private fun unregisterVpnObserver() {
        if (!vpnCallbackRegistered) return
        runCatching { cm.unregisterNetworkCallback(vpnCallback) }
        synchronized(activeVpnNetworks) { activeVpnNetworks.clear() }
        vpnCallbackRegistered = false
    }

    private fun registerBatteryReceiver() {
        if (batteryReceiverRegistered) return
        val sticky = registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it >= 0 }?.let {
            cachedBatteryTempC = (it / 10f).roundToInt()
        }
        batteryReceiverRegistered = true
    }

    private fun unregisterBatteryReceiver() {
        if (!batteryReceiverRegistered) return
        runCatching { unregisterReceiver(batteryReceiver) }
        batteryReceiverRegistered = false
    }

    private fun handleForegroundChanged(fg: String) {
        if (fg.isEmpty() || fg == packageName) return
        activePackage = fg
        val enabledSet = Prefs.getEnabledAppPackages()
        if (fg in enabledSet) {
            manualOverride = false
            showWidget(forPackage = fg)
        } else if (!manualOverride && isWidgetVisible) {
            hideWidget()
            maybeStopSelfIfIdle()
        } else {
            maybeStopSelfIfIdle()
        }
    }

    private fun isAccessibilityActive(): Boolean =
        PerfAccessibilityService.isRunning || PerfAccessibilityService.isEnabledInSettings(this)

    private fun currentAppKey(): String? =
        activePackage.takeIf { it.isNotEmpty() && it != packageName }

    private fun maybeStopSelfIfIdle() {
        if (isWidgetVisible) return
        if (isAccessibilityActive() || Prefs.getEnabledAppPackages().isEmpty()) {
            stopSelf()
        }
    }

    private fun getPhysicalScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val pt = Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(pt)
            pt.x to pt.y
        }
    }

    private fun clampToPhysicalBounds(
        lp: WindowManager.LayoutParams,
        view: PerfWidgetView,
        useCachedScreen: Boolean = false
    ) {
        val screenW: Int
        val screenH: Int
        if (useCachedScreen && lastScreenW > 0 && lastScreenH > 0) {
            screenW = lastScreenW
            screenH = lastScreenH
        } else {
            val (w, h) = getPhysicalScreenSize()
            lastScreenW = w
            lastScreenH = h
            screenW = w
            screenH = h
        }
        var w = view.width
        var h = view.height
        if (w <= 0 || h <= 0) {
            val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            view.measure(spec, spec)
            w = view.measuredWidth
            h = view.measuredHeight
        }
        val padX = view.getHitPadX()
        val minX = -padX
        val maxX = (screenW - w + padX).coerceAtLeast(minX)
        val maxY = (screenH - h).coerceAtLeast(0)
        lp.x = lp.x.coerceIn(minX, maxX)
        lp.y = lp.y.coerceIn(0, maxY)
    }

    private fun scheduleClamp(restoreAnchor: Boolean = false) {
        val v = widgetView ?: return
        val lp = widgetParams ?: return
        v.post {
            if (widgetView !== v || widgetParams !== lp) return@post
            val oldX = lp.x
            val oldY = lp.y
            if (restoreAnchor) {
                lp.x = savedAnchorX - v.getHitPadX()
                lp.y = savedAnchorY
            }
            clampToPhysicalBounds(lp, v, useCachedScreen = false)
            if (lp.x != oldX || lp.y != oldY) {
                runCatching { wm.updateViewLayout(v, lp) }
            }
            if (v.width > 0 && v.height > 0) {
                lastWindowW = v.width
                lastWindowH = v.height
            }
        }
    }

    private fun applyCollapseState(collapsed: Boolean) {
        val v = widgetView ?: return
        val lp = widgetParams ?: return
        val oldPad = v.getHitPadX()
        isCollapsed = collapsed
        v.setDisplayState(currentLayout, isCollapsed)
        val newPad = v.getHitPadX()
        lp.x -= (newPad - oldPad)
        clampToPhysicalBounds(lp, v, useCachedScreen = true)
        runCatching { wm.updateViewLayout(v, lp) }
        scheduleClamp()
    }

    private fun resetWidgetPositionNow() {
        val v = widgetView ?: return
        val lp = widgetParams ?: return
        savedAnchorX = Prefs.DEFAULT_X
        savedAnchorY = Prefs.DEFAULT_Y
        lp.x = savedAnchorX - v.getHitPadX()
        lp.y = savedAnchorY
        clampToPhysicalBounds(lp, v, useCachedScreen = false)
        runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun updateCachedRefreshRate() {
        val hz = runCatching {
            dm.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 120f
        }.getOrDefault(120f)
        cachedRefreshHz = if (hz >= 90f) 120 else 60
    }

    private fun startMinimalForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)

        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_text))
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    private fun showWidget(forPackage: String?) {
        if (!Settings.canDrawOverlays(this)) return

        val rule = Prefs.getAppRule(forPackage)
        currentLayout = rule?.layoutMode ?: Prefs.globalLayout
        val startX = rule?.x ?: Prefs.globalX
        val startY = rule?.y ?: Prefs.globalY
        savedAnchorX = startX
        savedAnchorY = startY
        val (sw, sh) = getPhysicalScreenSize()
        lastScreenW = sw
        lastScreenH = sh

        if (widgetView == null) {
            val view = PerfWidgetView(this)
            view.applyStyleAndRebuild(currentLayout, isCollapsed)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                buildWindowFlags(Prefs.isPinned),
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = startX - view.getHitPadX()
                y = startY
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            view.onContentShrank = {
                view.post {
                    if (widgetView === view && widgetParams === lp) {
                        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                        view.measure(spec, spec)
                        val newW = view.measuredWidth
                        val newH = view.measuredHeight
                        if (newW != lastWindowW || newH != lastWindowH) {
                            lastWindowW = newW
                            lastWindowH = newH
                            clampToPhysicalBounds(lp, view, useCachedScreen = true)
                            runCatching { wm.updateViewLayout(view, lp) }
                        }
                    }
                }
            }
            attachTouchHandlers(view, lp)
            clampToPhysicalBounds(lp, view, useCachedScreen = true)
            wm.addView(view, lp)
            widgetView = view
            widgetParams = lp
            lastWindowW = view.measuredWidth
            lastWindowH = view.measuredHeight
            scheduleClamp(restoreAnchor = true)
        } else {
            val v = widgetView!!
            val lp = widgetParams!!
            v.applyStyleAndRebuild(currentLayout, isCollapsed)
            lp.x = startX - v.getHitPadX()
            lp.y = startY
            lp.flags = buildWindowFlags(Prefs.isPinned)
            clampToPhysicalBounds(lp, v, useCachedScreen = true)
            runCatching { wm.updateViewLayout(v, lp) }
            scheduleClamp(restoreAnchor = true)
        }

        currentShownPackage = forPackage.orEmpty()
        isWidgetVisible = true
        resetLastPostedCache()
        syncDynamicSources()
        if (screenOn) startTelemetryLoops()
        resetAutoCollapse()
    }

    private fun hideWidget() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        closeQuickMenu()
        stopTelemetryLoops()
        unregisterDynamicSources()
        removeWidgetView()
        currentShownPackage = ""
        isWidgetVisible = false
    }

    private fun removeWidgetView() {
        widgetView?.let { runCatching { wm.removeView(it) } }
        widgetView = null
        widgetParams = null
        lastWindowW = 0
        lastWindowH = 0
    }

    private fun buildWindowFlags(pinned: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (pinned) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private fun applyPinFlags() {
        val v = widgetView ?: return
        val lp = widgetParams ?: return
        val targetFlags = buildWindowFlags(Prefs.isPinned)
        if (lp.flags == targetFlags) return
        lp.flags = targetFlags
        runCatching { wm.updateViewLayout(v, lp) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouchHandlers(view: PerfWidgetView, lp: WindowManager.LayoutParams) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startRawX = 0f
        var startRawY = 0f
        var startWinX = 0
        var startWinY = 0
        var dragging = false

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                applyCollapseState(!isCollapsed)
                resetAutoCollapse()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                openQuickMenu()
                return true
            }
        })

        view.setOnTouchListener { _, event ->
            if (Prefs.isPinned) return@setOnTouchListener false
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startWinX = lp.x
                    startWinY = lp.y
                    dragging = false
                    resetAutoCollapse()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startRawX).roundToInt()
                    val dy = (event.rawY - startRawY).roundToInt()
                    if (!dragging && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        lp.x = startWinX + dx
                        lp.y = startWinY + dy
                        clampToPhysicalBounds(lp, view, useCachedScreen = true)
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        clampToPhysicalBounds(lp, view, useCachedScreen = true)
                        savedAnchorX = lp.x + view.getHitPadX()
                        savedAnchorY = lp.y
                        Prefs.savePosition(currentAppKey(), savedAnchorX, savedAnchorY)
                        resetAutoCollapse()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun openQuickMenu() {
        closeQuickMenu()
        mainHandler.removeCallbacks(autoCollapseRunnable)

        val menu = QuickMenuPopup(
            context = this,
            currentLayoutProvider = { currentLayout },
            onLayoutSelected = { mode ->
                currentLayout = mode
                Prefs.saveLayout(currentAppKey(), mode)
            },
            onPinToggle = { Prefs.isPinned = !Prefs.isPinned },
            onHideWidget = {
                manualOverride = false
                hideWidget()
                maybeStopSelfIfIdle()
            },
            onClose = {
                closeQuickMenu()
                resetAutoCollapse()
            }
        )

        val widthPx = (resources.displayMetrics.density * 300f).roundToInt()
        val lp = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = 0.28f
        }
        wm.addView(menu, lp)
        menuView = menu
    }

    private fun closeQuickMenu() {
        menuView?.let { runCatching { wm.removeView(it) } }
        menuView = null
    }

    private fun resetAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        if (Prefs.autoCollapse && !isCollapsed && menuView == null) {
            mainHandler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_DELAY_MS)
        }
    }

    private fun resetLastPostedCache() {
        lastPostedCpu = Int.MIN_VALUE
        lastPostedGpu = Int.MIN_VALUE
        lastPostedSocd = Int.MIN_VALUE
        lastPostedFps = Int.MIN_VALUE
        lastPostedBat = Int.MIN_VALUE
        lastPostedRam = Int.MIN_VALUE
        lastPostedHz = Int.MIN_VALUE
        lastPostedPing = Int.MIN_VALUE
    }

    private fun restartTelemetryLoops() {
        telemetryJob?.cancel()
        telemetryJob = null
        pingJob?.cancel()
        pingJob = null
        resetLastPostedCache()
        startTelemetryLoops()
    }

    private fun syncTelemetryLoops() {
        if (!isWidgetVisible || !screenOn) return
        val active = Prefs.activeMetrics()
        val wantTelemetry = active.any { it != MetricType.PING }
        val wantPing = MetricType.PING in active
        val wantFps = MetricType.FPS in active

        if (wantTelemetry && telemetryJob?.isActive != true) {
            startMainTelemetryLoop()
        } else if (!wantTelemetry && telemetryJob?.isActive == true) {
            telemetryJob?.cancel()
            telemetryJob = null
        }

        if (wantPing && pingJob?.isActive != true) {
            startPingLoop()
        } else if (!wantPing && pingJob?.isActive == true) {
            pingJob?.cancel()
            pingJob = null
        }

        if (!wantFps && fpsWasRequested) {
            fpsWasRequested = false
            serviceScope.launch {
                runCatching { ShizukuController.service?.setFpsEnabled(false) }
            }
        }
    }

    private fun startTelemetryLoops() {
        syncTelemetryLoops()
    }

    private fun startMainTelemetryLoop() {
        if (telemetryJob?.isActive == true) return
        telemetryJob = serviceScope.launch {
            while (isActive) {
                val active = Prefs.activeMetrics()
                val wantSocd = MetricType.SOCD in active
                val wantFps = MetricType.FPS in active
                val directSocd = if (wantSocd) readDirectThermal(Prefs.thermalSensor) else Int.MIN_VALUE

                var flags = 0
                if (MetricType.CPU in active) flags = flags or TelemetryUserService.FLAG_CPU
                if (MetricType.GPU in active) flags = flags or TelemetryUserService.FLAG_GPU
                if (wantSocd && directSocd == Int.MIN_VALUE) {
                    flags = flags or TelemetryUserService.FLAG_SOCD
                }
                if (wantFps) {
                    flags = flags or TelemetryUserService.FLAG_FPS
                    fpsWasRequested = true
                }

                val shizukuData = if (flags != 0) {
                    runCatching {
                        ShizukuController.service?.readTelemetry(
                            Prefs.thermalSensor,
                            flags,
                            activePackage
                        )
                    }.getOrNull()
                } else null

                val ramPct = if (MetricType.RAM in active) readRamPercent() else -1
                val batTemp = if (MetricType.TEMP in active) cachedBatteryTempC else -1
                val hz = cachedRefreshHz

                val cpuVal = shizukuData?.getOrNull(0) ?: -1
                val gpuVal = shizukuData?.getOrNull(1) ?: -1
                val socdVal = if (wantSocd) {
                    if (directSocd != Int.MIN_VALUE) directSocd
                    else (shizukuData?.getOrNull(2) ?: -1)
                } else -1
                val fpsVal = shizukuData?.getOrNull(3) ?: -1

                // Не будим UI-поток, если ни одно значение не изменилось
                if (cpuVal != lastPostedCpu ||
                    gpuVal != lastPostedGpu ||
                    socdVal != lastPostedSocd ||
                    fpsVal != lastPostedFps ||
                    batTemp != lastPostedBat ||
                    ramPct != lastPostedRam ||
                    hz != lastPostedHz
                ) {
                    lastPostedCpu = cpuVal
                    lastPostedGpu = gpuVal
                    lastPostedSocd = socdVal
                    lastPostedFps = fpsVal
                    lastPostedBat = batTemp
                    lastPostedRam = ramPct
                    lastPostedHz = hz

                    mainHandler.post {
                        val updated = latestSnapshot.copy(
                            cpu = cpuVal,
                            gpu = gpuVal,
                            socdTemp = socdVal,
                            fps = fpsVal,
                            batteryTemp = batTemp,
                            ram = ramPct,
                            refreshHz = hz
                        )
                        latestSnapshot = updated
                        widgetView?.updateSnapshot(updated)
                    }
                }

                delay(Prefs.pollIntervalMs)
            }
        }
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = serviceScope.launch {
            while (isActive) {
                val useHttp = when (Prefs.pingMode) {
                    PingMode.TCP -> false
                    PingMode.HTTP -> true
                    PingMode.AUTO -> vpnActive
                }
                val rtt = if (useHttp) {
                    PingMonitor.measureHttpPingMs(Prefs.pingHost)
                } else {
                    PingMonitor.measureTcpPingMs(Prefs.pingHost)
                }
                if (rtt != lastPostedPing) {
                    lastPostedPing = rtt
                    mainHandler.post {
                        val updated = latestSnapshot.copy(pingMs = rtt)
                        latestSnapshot = updated
                        widgetView?.updateSnapshot(updated)
                    }
                }
                delay(Prefs.pingIntervalMs)
            }
        }
    }

    private fun stopTelemetryLoops() {
        telemetryJob?.cancel()
        telemetryJob = null
        pingJob?.cancel()
        pingJob = null
        if (fpsWasRequested) {
            fpsWasRequested = false
            serviceScope.launch {
                runCatching { ShizukuController.service?.setFpsEnabled(false) }
            }
        }
    }

    // --- Прямое чтение T2 (SOCD) без Shizuku через постоянный дескриптор + Os.pread ---
    private fun closeDirectThermalRaf() {
        runCatching { directTempRaf?.close() }
        directTempRaf = null
        directTempRafPath = ""
    }

    private fun readDirectThermal(sensorName: String): Int {
        when (Prefs.directThermalState) {
            0 -> return Int.MIN_VALUE
            1 -> {
                val path = Prefs.directThermalPath
                val raf = if (directTempRaf != null && directTempRafPath == path) {
                    directTempRaf!!
                } else {
                    closeDirectThermalRaf()
                    runCatching { RandomAccessFile(path, "r") }.getOrNull()?.also {
                        directTempRaf = it
                        directTempRafPath = path
                    } ?: return Int.MIN_VALUE
                }
                val v = preadTempIntC(raf)
                if (v == Int.MIN_VALUE) closeDirectThermalRaf()
                return v
            }
        }

        val found = findDirectThermalFile(sensorName)
        if (found != null) {
            val raf = runCatching { RandomAccessFile(found, "r") }.getOrNull()
            if (raf != null) {
                val testVal = preadTempIntC(raf)
                if (testVal != Int.MIN_VALUE) {
                    closeDirectThermalRaf()
                    directTempRaf = raf
                    directTempRafPath = found.path
                    Prefs.setDirectThermalResult(sensorName, found.path)
                    return testVal
                }
                runCatching { raf.close() }
            }
        }
        closeDirectThermalRaf()
        Prefs.setDirectThermalResult(sensorName, null)
        return Int.MIN_VALUE
    }

    private fun findDirectThermalFile(targetName: String): File? {
        val dir = File("/sys/class/thermal")
        val listed = runCatching { dir.listFiles() }.getOrNull()
        if (listed != null) {
            listed.forEach { zone ->
                if (!zone.name.startsWith("thermal_zone")) return@forEach
                val matches = runCatching {
                    File(zone, "type").readText().trim() == targetName
                }.getOrDefault(false)
                if (matches) {
                    val tempFile = File(zone, "temp")
                    val raf = runCatching { RandomAccessFile(tempFile, "r") }.getOrNull()
                    if (raf != null) {
                        val ok = preadTempIntC(raf) != Int.MIN_VALUE
                        runCatching { raf.close() }
                        if (ok) return tempFile
                    }
                }
            }
            return null
        }
        for (i in 0..119) {
            val matches = runCatching {
                File("/sys/class/thermal/thermal_zone$i/type").readText().trim() == targetName
            }.getOrDefault(false)
            if (matches) {
                val tempFile = File("/sys/class/thermal/thermal_zone$i/temp")
                val raf = runCatching { RandomAccessFile(tempFile, "r") }.getOrNull()
                if (raf != null) {
                    val ok = preadTempIntC(raf) != Int.MIN_VALUE
                    runCatching { raf.close() }
                    if (ok) return tempFile
                }
            }
        }
        return null
    }

    private fun preadTempIntC(raf: RandomAccessFile): Int {
        val len = try {
            Os.pread(raf.fd, directTempBuf, 0, directTempBuf.size, 0L)
        } catch (_: Throwable) {
            return Int.MIN_VALUE
        }
        if (len <= 0) return Int.MIN_VALUE
        var i = 0
        while (i < len && directTempBuf[i] <= ' '.code.toByte()) i++
        if (i >= len) return Int.MIN_VALUE
        var negative = false
        if (directTempBuf[i] == '-'.code.toByte()) {
            negative = true
            i++
        }
        var intPart = 0L
        var fracPart = 0L
        var fracScale = 1L
        var inFrac = false
        var hasDigit = false
        while (i < len) {
            val c = directTempBuf[i].toInt()
            if (c in '0'.code..'9'.code) {
                hasDigit = true
                val digit = c - '0'.code
                if (!inFrac) {
                    if (intPart < 10_000_000L) intPart = intPart * 10L + digit
                } else if (fracScale < 1000L) {
                    fracPart = fracPart * 10L + digit
                    fracScale *= 10L
                }
                i++
            } else if (c == '.'.code && !inFrac) {
                inFrac = true
                i++
            } else break
        }
        if (!hasDigit) return Int.MIN_VALUE
        val rounded = if (intPart >= 1000L) {
            ((intPart + 500L) / 1000L).toInt()
        } else {
            val bump = if (fracScale > 1L && fracPart * 2L >= fracScale) 1 else 0
            (intPart + bump).toInt()
        }
        return if (negative) -rounded else rounded
    }

    // --- Резервный наблюдатель приложений (только если выключены Спец. возможности) ---
    private fun syncWatcherState() {
        if (isAccessibilityActive()) {
            stopAppWatcherLoop()
            return
        }
        if (screenOn && Prefs.getEnabledAppPackages().isNotEmpty()) {
            startAppWatcherLoop()
        } else {
            stopAppWatcherLoop()
        }
    }

    private fun startAppWatcherLoop() {
        if (watcherJob?.isActive == true) return
        hasUsagePermCached = checkUsageAccessNow()
        if (!opListenerRegistered) {
            runCatching {
                appOps.startWatchingMode(AppOpsManager.OPSTR_GET_USAGE_STATS, packageName, opChangedListener)
                opListenerRegistered = true
            }
        }
        watcherJob = serviceScope.launch {
            var lastHandledPkg = ""
            while (isActive) {
                val fg = detectForegroundPackage()
                if (fg.isNotEmpty() && fg != lastHandledPkg) {
                    lastHandledPkg = fg
                    mainHandler.post { handleForegroundChanged(fg) }
                }
                delay(1200L)
            }
        }
    }

    private fun stopAppWatcherLoop() {
        watcherJob?.cancel()
        watcherJob = null
        if (opListenerRegistered) {
            runCatching { appOps.stopWatchingMode(opChangedListener) }
            opListenerRegistered = false
        }
    }

    private fun checkUsageAccessNow(): Boolean {
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun detectForegroundPackage(): String {
        val now = System.currentTimeMillis()
        if (hasUsagePermCached) {
            val fromMs = if (lastUsageQueryMs == 0L) now - 60_000L else lastUsageQueryMs
            var maxTs = fromMs
            val resumedType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                1
            }
            runCatching {
                val events = usm.queryEvents(fromMs, now)
                val event = UsageEvents.Event()
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    if (event.timeStamp > maxTs) maxTs = event.timeStamp
                    if (event.eventType == resumedType) {
                        val pkg = event.packageName
                        if (!pkg.isNullOrEmpty()) lastKnownFgPkg = pkg
                    }
                }
            }
            lastUsageQueryMs = if (maxTs > fromMs) maxTs + 1L else (now - 500L).coerceAtLeast(0L)
            if (lastKnownFgPkg.isNotEmpty()) return lastKnownFgPkg
        }

        return runCatching {
            ShizukuController.service?.foregroundPackage.orEmpty().also {
                if (it.isNotEmpty()) lastKnownFgPkg = it
            }
        }.getOrDefault("")
    }

    private fun readRamPercent(): Int {
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        if (info.totalMem <= 0L) return -1
        val used = (info.totalMem - info.availMem).coerceAtLeast(0L)
        return ((used * 100.0) / info.totalMem).roundToInt().coerceIn(0, 100)
    }
}