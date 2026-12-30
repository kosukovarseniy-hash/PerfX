package com.perfx.monitor.telemetry

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.perfx.monitor.BuildConfig
import com.perfx.monitor.ITelemetryService
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArraySet

object ShizukuController {
    const val REQ_CODE = 1001

    @Volatile
    var service: ITelemetryService? = null
        private set

    @Volatile
    private var initialized = false

    private var bound = false
    private val statusListeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

    private val args by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, TelemetryUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("telemetry")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = if (binder != null && binder.pingBinder()) {
                ITelemetryService.Stub.asInterface(binder)
            } else null
            notifyListeners(service != null)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
            notifyListeners(false)
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        service = null
        bound = false
        notifyListeners(false)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        if (hasPermission()) bind()
    }

    fun init() {
        if (initialized) return
        initialized = true
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
    }

    fun addStatusListener(listener: (Boolean) -> Unit) {
        statusListeners.add(listener)
        listener(service != null)
    }

    fun removeStatusListener(listener: (Boolean) -> Unit) {
        statusListeners.remove(listener)
    }

    private fun notifyListeners(connected: Boolean) {
        statusListeners.forEach { it(connected) }
    }

    fun isShizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean {
        if (!isShizukuRunning()) return false
        return runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestPermission() {
        if (!isShizukuRunning()) return
        runCatching {
            if (!Shizuku.isPreV11() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQ_CODE)
            }
        }
    }

    fun bind() {
        if (!hasPermission() || service != null || bound) return
        runCatching {
            bound = true
            Shizuku.bindUserService(args, connection)
        }.onFailure {
            bound = false
        }
    }

    fun unbind() {
        if (!bound && service == null) return
        runCatching {
            Shizuku.unbindUserService(args, connection, true)
        }
        service = null
        bound = false
        notifyListeners(false)
    }
}