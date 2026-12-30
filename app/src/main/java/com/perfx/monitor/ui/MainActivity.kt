package com.perfx.monitor.ui

import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.perfx.monitor.PerfAccessibilityService
import com.perfx.monitor.R
import com.perfx.monitor.data.LayoutMode
import com.perfx.monitor.data.PingMode
import com.perfx.monitor.data.Prefs
import com.perfx.monitor.databinding.ActivityMainBinding
import com.perfx.monitor.overlay.OverlayService
import com.perfx.monitor.telemetry.ShizukuController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.math.BigDecimal
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var appsAdapter: AppRulesAdapter
    private lateinit var metricAdapter: MetricOrderAdapter

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == ShizukuController.REQ_CODE && result == PackageManager.PERMISSION_GRANTED) {
            ShizukuController.bind()
            Toast.makeText(this, R.string.toast_shizuku_connected, Toast.LENGTH_SHORT).show()
        }
        refreshStatuses()
    }

    private val shizukuStatusListener: (Boolean) -> Unit = {
        runOnUiThread { refreshStatuses() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ShizukuController.init()
        Shizuku.addRequestPermissionResultListener(shizukuPermListener)
        ShizukuController.addStatusListener(shizukuStatusListener)

        setupPermissionsCard()
        setupControlsCard()
        setupLayoutCard()
        setupMetricsCard()
        setupAppearanceCard()
        setupTelemetryCard()
        setupAppsCard()

        refreshStatuses()
        loadInstalledApps()

        if (Settings.canDrawOverlays(this) &&
            Prefs.getEnabledAppPackages().isNotEmpty() &&
            !PerfAccessibilityService.isEnabledInSettings(this)
        ) {
            OverlayService.sendAction(this, OverlayService.ACTION_START_SERVICE)
        }
    }

    override fun onResume() {
        super.onResume()
        if (ShizukuController.isShizukuRunning() &&
            ShizukuController.hasPermission() &&
            ShizukuController.service == null
        ) {
            ShizukuController.bind()
        }
        refreshStatuses()
        updatePinButtonText()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
        ShizukuController.removeStatusListener(shizukuStatusListener)
        super.onDestroy()
    }

    private fun setupPermissionsCard() {
        binding.btnOverlayPerm.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }
        binding.btnUsagePerm.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        binding.btnAccessibilityPerm.setOnClickListener {
            Toast.makeText(this, R.string.perm_a11y_toast, Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnShizukuPerm.setOnClickListener {
            if (!ShizukuController.isShizukuRunning()) {
                val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if (launch != null) {
                    startActivity(launch)
                } else {
                    Toast.makeText(this, R.string.toast_shizuku_start_first, Toast.LENGTH_SHORT).show()
                }
            } else if (!ShizukuController.hasPermission()) {
                ShizukuController.requestPermission()
            } else {
                ShizukuController.bind()
                Toast.makeText(this, R.string.toast_shizuku_already_active, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setupControlsCard() {
        binding.btnEnable.setOnClickListener {
            if (!ensureOverlayPermission()) return@setOnClickListener
            OverlayService.sendAction(this, OverlayService.ACTION_SHOW)
        }
        binding.btnDisable.setOnClickListener {
            OverlayService.sendAction(this, OverlayService.ACTION_HIDE)
        }
        binding.btnToggle.setOnClickListener {
            if (!ensureOverlayPermission()) return@setOnClickListener
            OverlayService.sendAction(this, OverlayService.ACTION_TOGGLE)
        }
        binding.btnPinToggle.setOnClickListener {
            Prefs.isPinned = !Prefs.isPinned
            updatePinButtonText()
        }
        binding.btnResetPosition.setOnClickListener {
            Prefs.resetAllPositions()
            Toast.makeText(this, R.string.toast_pos_reset, Toast.LENGTH_SHORT).show()
        }
        binding.switchAutoCollapse.isChecked = Prefs.autoCollapse
        binding.switchAutoCollapse.setOnCheckedChangeListener { _, isChecked ->
            Prefs.autoCollapse = isChecked
        }
    }

    private fun updatePinButtonText() {
        binding.btnPinToggle.setText(if (Prefs.isPinned) R.string.btn_unpin else R.string.btn_pin)
    }

    private fun setupLayoutCard() {
        val checkedId = when (Prefs.globalLayout) {
            LayoutMode.VERTICAL -> R.id.btnLayoutVert
            LayoutMode.HORIZONTAL -> R.id.btnLayoutHoriz
            LayoutMode.SQUARE -> R.id.btnLayoutSquare
        }
        binding.toggleLayoutGroup.check(checkedId)
        binding.toggleLayoutGroup.addOnButtonCheckedListener { _, id, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (id) {
                R.id.btnLayoutHoriz -> LayoutMode.HORIZONTAL
                R.id.btnLayoutSquare -> LayoutMode.SQUARE
                else -> LayoutMode.VERTICAL
            }
            Prefs.globalLayout = mode
        }
    }

    private fun setupMetricsCard() {
        val order = Prefs.metricOrder.toMutableList()
        lateinit var touchHelper: ItemTouchHelper
        metricAdapter = MetricOrderAdapter(
            items = order,
            onStartDrag = { vh -> touchHelper.startDrag(vh) }
        )
        touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun isLongPressDragEnabled(): Boolean = false

            override fun onMove(
                rv: RecyclerView,
                source: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                metricAdapter.moveItem(source.bindingAdapterPosition, target.bindingAdapterPosition)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(rv: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(rv, viewHolder)
                metricAdapter.commitOrder()
            }
        })
        binding.rvMetrics.layoutManager = LinearLayoutManager(this)
        binding.rvMetrics.adapter = metricAdapter
        touchHelper.attachToRecyclerView(binding.rvMetrics)
    }

    private fun setupAppearanceCard() {
        binding.seekBgAlpha.progress = Prefs.bgAlpha
        binding.tvBgAlphaLabel.text = getString(R.string.label_bg_alpha, Prefs.bgAlpha)
        binding.seekBgAlpha.setOnSeekBarChangeListener(simpleSeek { p ->
            Prefs.bgAlpha = p
            binding.tvBgAlphaLabel.text = getString(R.string.label_bg_alpha, p)
        })

        binding.seekContentAlpha.progress = (Prefs.contentAlpha - 10).coerceIn(0, 90)
        binding.tvContentAlphaLabel.text = getString(R.string.label_content_alpha, Prefs.contentAlpha)
        binding.seekContentAlpha.setOnSeekBarChangeListener(simpleSeek { p ->
            val v = p + 10
            Prefs.contentAlpha = v
            binding.tvContentAlphaLabel.text = getString(R.string.label_content_alpha, v)
        })

        updateSwatch(binding.viewBgColorSwatch, Prefs.bgColor)
        binding.btnPickBgColor.setOnClickListener {
            ColorPickerDialog.show(this, getString(R.string.label_bg_color), Prefs.bgColor) { color ->
                Prefs.bgColor = color
                updateSwatch(binding.viewBgColorSwatch, color)
            }
        }

        binding.switchBorder.isChecked = Prefs.showBorder
        binding.switchBorder.setOnCheckedChangeListener { _, isChecked ->
            Prefs.showBorder = isChecked
        }
        updateSwatch(binding.viewBorderColorSwatch, Prefs.borderColor)
        binding.btnPickBorderColor.setOnClickListener {
            ColorPickerDialog.show(this, getString(R.string.label_border_color), Prefs.borderColor) { color ->
                Prefs.borderColor = color
                updateSwatch(binding.viewBorderColorSwatch, color)
            }
        }

        val scalePct = (Prefs.scale * 100f).roundToInt().coerceIn(10, 300)
        binding.seekScale.progress = scalePct - 10
        binding.tvScaleLabel.text = getString(R.string.label_scale, scalePct)
        binding.seekScale.setOnSeekBarChangeListener(simpleSeek { p ->
            val pct = p + 10
            Prefs.scale = pct / 100f
            binding.tvScaleLabel.text = getString(R.string.label_scale, pct)
        })
        binding.btnResetScale.setOnClickListener {
            Prefs.scale = 1.0f
            binding.seekScale.progress = 90
            binding.tvScaleLabel.text = getString(R.string.label_scale, 100)
        }

        binding.switchNarrowMode.isChecked = Prefs.narrowMode
        binding.switchNarrowMode.setOnCheckedChangeListener { _, isChecked ->
            Prefs.narrowMode = isChecked
        }
    }

    private fun setupTelemetryCard() {
        binding.etPollSec.setText(formatSecValue(Prefs.pollIntervalMs))
        updatePollHint(Prefs.pollIntervalMs)
        val applyPoll = {
            val parsed = parseIntervalMs(binding.etPollSec.text.toString())
            if (parsed == null) {
                Toast.makeText(this, R.string.toast_interval_range, Toast.LENGTH_SHORT).show()
            } else {
                Prefs.pollIntervalMs = parsed
                val fmt = formatSecValue(parsed)
                binding.etPollSec.setText(fmt)
                updatePollHint(parsed)
                Toast.makeText(this, getString(R.string.toast_poll_saved, fmt), Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnSavePoll.setOnClickListener { applyPoll() }
        binding.etPollSec.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyPoll()
                true
            } else false
        }

        binding.etPingIntervalSec.setText(formatSecValue(Prefs.pingIntervalMs))
        updatePingHint(Prefs.pingIntervalMs)
        val applyPingInterval = {
            val parsed = parseIntervalMs(binding.etPingIntervalSec.text.toString())
            if (parsed == null) {
                Toast.makeText(this, R.string.toast_interval_range, Toast.LENGTH_SHORT).show()
            } else {
                Prefs.pingIntervalMs = parsed
                val fmt = formatSecValue(parsed)
                binding.etPingIntervalSec.setText(fmt)
                updatePingHint(parsed)
                Toast.makeText(this, getString(R.string.toast_ping_saved, fmt), Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnSavePingInterval.setOnClickListener { applyPingInterval() }
        binding.etPingIntervalSec.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyPingInterval()
                true
            } else false
        }

        val pingModeId = when (Prefs.pingMode) {
            PingMode.AUTO -> R.id.btnPingAuto
            PingMode.TCP -> R.id.btnPingTcp
            PingMode.HTTP -> R.id.btnPingHttp
        }
        binding.togglePingModeGroup.check(pingModeId)
        binding.togglePingModeGroup.addOnButtonCheckedListener { _, id, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (id) {
                R.id.btnPingTcp -> PingMode.TCP
                R.id.btnPingHttp -> PingMode.HTTP
                else -> PingMode.AUTO
            }
            Prefs.pingMode = mode
        }

        binding.etPingHost.setText(Prefs.pingHost)
        binding.btnSavePingHost.setOnClickListener {
            val host = binding.etPingHost.text.toString().trim().ifEmpty { "8.8.8.8" }
            Prefs.pingHost = host
            binding.etPingHost.setText(host)
            Toast.makeText(this, getString(R.string.toast_ping_host_saved, host), Toast.LENGTH_SHORT).show()
        }

        binding.tvThermalSensor.text = getString(R.string.label_thermal_sensor, Prefs.thermalSensor)
        binding.btnPickSensor.setOnClickListener {
            val svc = ShizukuController.service
            if (svc == null) {
                Toast.makeText(this, R.string.toast_shizuku_connect_first, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val sensors = withContext(Dispatchers.IO) {
                    runCatching { svc.listThermalSensors().toList() }.getOrDefault(emptyList())
                }
                if (sensors.isEmpty()) {
                    Toast.makeText(this@MainActivity, R.string.toast_sensors_unavailable, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val arr = sensors.toTypedArray()
                val checked = sensors.indexOf(Prefs.thermalSensor).coerceAtLeast(0)
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(R.string.dialog_sensor_title)
                    .setSingleChoiceItems(arr, checked) { dialog, which ->
                        Prefs.thermalSensor = arr[which]
                        binding.tvThermalSensor.text = getString(R.string.label_thermal_sensor, arr[which])
                        dialog.dismiss()
                    }
                    .setNegativeButton(R.string.dialog_cancel, null)
                    .show()
            }
        }
    }

    private fun updatePollHint(ms: Long) {
        when {
            ms < 100L -> {
                binding.tvPollHint.setText(R.string.hint_poll_critical)
                binding.tvPollHint.setTextColor(getColor(R.color.accent_red))
            }
            ms < 500L -> {
                binding.tvPollHint.setText(R.string.hint_poll_warn)
                binding.tvPollHint.setTextColor(getColor(R.color.accent_yellow))
            }
            else -> {
                binding.tvPollHint.setText(R.string.hint_poll_default)
                binding.tvPollHint.setTextColor(getColor(R.color.text_secondary))
            }
        }
    }

    private fun updatePingHint(ms: Long) {
        if (ms < 500L) {
            binding.tvPingIntervalHint.setText(R.string.hint_ping_warn)
            binding.tvPingIntervalHint.setTextColor(getColor(R.color.accent_yellow))
        } else {
            binding.tvPingIntervalHint.setText(R.string.hint_ping_default)
            binding.tvPingIntervalHint.setTextColor(getColor(R.color.text_secondary))
        }
    }

    private fun parseIntervalMs(raw: String): Long? {
        val clean = raw.trim().replace(',', '.')
        val sec = clean.toDoubleOrNull() ?: return null
        if (!sec.isFinite() || sec <= 0.0) return null
        return (sec * 1000.0).roundToLong().coerceIn(Prefs.MIN_INTERVAL_MS, Prefs.MAX_INTERVAL_MS)
    }

    private fun formatSecValue(ms: Long): String =
        BigDecimal.valueOf(ms)
            .divide(BigDecimal.valueOf(1000L))
            .stripTrailingZeros()
            .toPlainString()

    private fun setupAppsCard() {
        appsAdapter = AppRulesAdapter(packageManager, lifecycleScope) { _, enabled ->
            updateEnabledAppsCount()
            if (enabled &&
                Settings.canDrawOverlays(this) &&
                !PerfAccessibilityService.isEnabledInSettings(this)
            ) {
                OverlayService.sendAction(this, OverlayService.ACTION_START_SERVICE)
            }
        }
        binding.rvApps.layoutManager = LinearLayoutManager(this)
        binding.rvApps.adapter = appsAdapter

        binding.etAppSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                appsAdapter.applyFilter(s?.toString().orEmpty())
            }
        })
    }

    private fun loadInstalledApps() {
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) {
                val enabled = Prefs.getEnabledAppPackages()
                val pm = packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
                val seen = HashSet<String>(resolved.size)
                resolved.asSequence()
                    .mapNotNull { ri ->
                        val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg == packageName || !seen.add(pkg)) return@mapNotNull null
                        val label = ri.loadLabel(pm).toString()
                        InstalledAppItem(
                            packageName = pkg,
                            label = label,
                            searchKey = "${label.lowercase()} ${pkg.lowercase()}",
                            enabled = pkg in enabled
                        )
                    }
                    .sortedWith(compareByDescending<InstalledAppItem> { it.enabled }.thenBy { it.label.lowercase() })
                    .toList()
            }
            appsAdapter.submitAll(list)
            updateEnabledAppsCount()
        }
    }

    private fun updateEnabledAppsCount() {
        binding.tvAppsCount.text = getString(R.string.section_apps_count, Prefs.getEnabledAppPackages().size)
    }

    private fun refreshStatuses() {
        val overlayOk = Settings.canDrawOverlays(this)
        binding.tvOverlayStatus.setText(if (overlayOk) R.string.perm_overlay_ok else R.string.perm_overlay_missing)
        binding.tvOverlayStatus.setTextColor(getColor(if (overlayOk) R.color.accent_green else R.color.accent_red))

        val usageOk = hasUsageStatsPermission()
        binding.tvUsageStatus.setText(if (usageOk) R.string.perm_usage_ok else R.string.perm_usage_missing)
        binding.tvUsageStatus.setTextColor(getColor(if (usageOk) R.color.accent_green else R.color.accent_yellow))

        val a11yOk = PerfAccessibilityService.isRunning || PerfAccessibilityService.isEnabledInSettings(this)
        binding.tvAccessibilityStatus.setText(if (a11yOk) R.string.perm_a11y_ok else R.string.perm_a11y_missing)
        binding.tvAccessibilityStatus.setTextColor(getColor(if (a11yOk) R.color.accent_green else R.color.accent_yellow))

        val shizukuRunning = ShizukuController.isShizukuRunning()
        val shizukuPerm = ShizukuController.hasPermission()
        val shizukuSvc = ShizukuController.service != null
        binding.tvShizukuStatus.setText(
            when {
                shizukuSvc -> R.string.perm_shizuku_connected
                shizukuPerm -> R.string.perm_shizuku_granted
                shizukuRunning -> R.string.perm_shizuku_need_perm
                else -> R.string.perm_shizuku_not_running
            }
        )
        binding.tvShizukuStatus.setTextColor(
            getColor(
                when {
                    shizukuSvc || shizukuPerm -> R.color.accent_green
                    shizukuRunning -> R.color.accent_yellow
                    else -> R.color.accent_red
                }
            )
        )
        binding.btnShizukuPerm.setText(if (!shizukuRunning) R.string.btn_open else R.string.btn_request)
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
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

    private fun ensureOverlayPermission(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        Toast.makeText(this, R.string.perm_overlay_hint, Toast.LENGTH_SHORT).show()
        binding.btnOverlayPerm.performClick()
        return false
    }

    private fun updateSwatch(view: View, color: Int) {
        val d = resources.displayMetrics.density
        view.background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = 8f * d
            setStroke((1.2f * d).toInt(), Color.parseColor("#66FFFFFF"))
        }
    }

    private fun simpleSeek(onProgress: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onProgress(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    }
}