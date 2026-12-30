package com.perfx.monitor.data

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Build
import org.json.JSONObject
import java.util.EnumMap
import java.util.concurrent.CopyOnWriteArraySet

enum class PrefChange {
    APPEARANCE,
    LAYOUT_OR_METRICS,
    PIN,
    TELEMETRY,
    AUTO_COLLAPSE,
    APP_RULES,
    RESET_POSITION
}

object Prefs {
    private const val FILE_NAME = "perfx_prefs"
    const val DEFAULT_X = 24
    const val DEFAULT_Y = 260
    const val MIN_INTERVAL_MS = 10L
    const val MAX_INTERVAL_MS = 7_200_000L

    private const val KEY_METRIC_ORDER = "metric_order"
    private const val KEY_METRIC_ENABLED = "metric_enabled_"
    private const val KEY_BG_COLOR = "bg_color"
    private const val KEY_BG_ALPHA = "bg_alpha"
    private const val KEY_CONTENT_ALPHA = "content_alpha"
    private const val KEY_SHOW_BORDER = "show_border"
    private const val KEY_BORDER_COLOR = "border_color"
    private const val KEY_SCALE = "widget_scale"
    private const val KEY_NARROW_MODE = "narrow_mode"
    private const val KEY_PINNED = "widget_pinned"
    private const val KEY_AUTO_COLLAPSE = "auto_collapse"
    private const val KEY_POLL_MS = "poll_interval_ms"
    private const val KEY_PING_MS = "ping_interval_ms"
    private const val KEY_PING_HOST = "ping_host"
    private const val KEY_PING_MODE = "ping_mode"
    private const val KEY_THERMAL_SENSOR = "thermal_sensor"
    private const val KEY_GLOBAL_X = "global_x"
    private const val KEY_GLOBAL_Y = "global_y"
    private const val KEY_GLOBAL_LAYOUT = "global_layout"
    private const val KEY_APP_RULES = "app_rules_json"

    // Однократный кэш прямого доступа к датчику T2 (сбрасывается при смене датчика или обновлении ОС)
    private const val KEY_DIRECT_THERMAL_CHECKED = "direct_thermal_checked"
    private const val KEY_DIRECT_THERMAL_FP = "direct_thermal_fp"
    private const val KEY_DIRECT_THERMAL_SENSOR = "direct_thermal_sensor"
    private const val KEY_DIRECT_THERMAL_PATH = "direct_thermal_path"

    private lateinit var sp: SharedPreferences
    private val listeners = CopyOnWriteArraySet<(PrefChange) -> Unit>()

    @Volatile private var cachedMetricOrder: List<MetricType> = MetricType.entries
    @Volatile private var cachedEnabledMap: Map<MetricType, Boolean> = emptyMap()
    @Volatile private var cachedActiveMetrics: List<MetricType> = emptyList()
    @Volatile private var cachedRules: Map<String, AppRule> = emptyMap()
    @Volatile private var cachedEnabledPackages: Set<String> = emptySet()

    @Volatile private var _bgColor: Int = Color.parseColor("#0D1220")
    @Volatile private var _bgAlpha: Int = 90
    @Volatile private var _contentAlpha: Int = 100
    @Volatile private var _showBorder: Boolean = true
    @Volatile private var _borderColor: Int = Color.parseColor("#4A8FE7")
    @Volatile private var _scale: Float = 1.0f
    @Volatile private var _narrowMode: Boolean = false
    @Volatile private var _isPinned: Boolean = false
    @Volatile private var _autoCollapse: Boolean = true
    @Volatile private var _pollIntervalMs: Long = 1000L
    @Volatile private var _pingIntervalMs: Long = 2000L
    @Volatile private var _pingHost: String = "8.8.8.8"
    @Volatile private var _pingMode: PingMode = PingMode.AUTO
    @Volatile private var _thermalSensor: String = "socd"
    @Volatile private var _globalX: Int = DEFAULT_X
    @Volatile private var _globalY: Int = DEFAULT_Y
    @Volatile private var _globalLayout: LayoutMode = LayoutMode.VERTICAL

    // -1 = ещё не проверяли, 0 = недоступно (использовать Shizuku), 1 = доступно напрямую
    @Volatile var directThermalState: Int = -1
        private set
    @Volatile var directThermalPath: String = ""
        private set

    fun init(context: Context) {
        sp = context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
        loadAllCaches()
    }

    private fun loadAllCaches() {
        val rawOrder = sp.getString(KEY_METRIC_ORDER, null)
        val parsed = rawOrder?.split(",")?.mapNotNull { MetricType.fromId(it) }.orEmpty()
        val order = parsed.toMutableList()
        MetricType.entries.forEach { if (it !in order) order.add(it) }
        cachedMetricOrder = order.toList()

        val enabledMap = EnumMap<MetricType, Boolean>(MetricType::class.java)
        MetricType.entries.forEach { m ->
            val defaultOn = m != MetricType.RAM
            enabledMap[m] = sp.getBoolean(KEY_METRIC_ENABLED + m.id, defaultOn)
        }
        cachedEnabledMap = enabledMap
        cachedActiveMetrics = cachedMetricOrder.filter { enabledMap[it] == true }

        _bgColor = sp.getInt(KEY_BG_COLOR, Color.parseColor("#0D1220"))
        _bgAlpha = sp.getInt(KEY_BG_ALPHA, 90).coerceIn(0, 100)
        _contentAlpha = sp.getInt(KEY_CONTENT_ALPHA, 100).coerceIn(10, 100)
        _showBorder = sp.getBoolean(KEY_SHOW_BORDER, true)
        _borderColor = sp.getInt(KEY_BORDER_COLOR, Color.parseColor("#4A8FE7"))
        _scale = sp.getFloat(KEY_SCALE, 1.0f).coerceIn(0.1f, 3.0f)
        _narrowMode = sp.getBoolean(KEY_NARROW_MODE, false)
        _isPinned = sp.getBoolean(KEY_PINNED, false)
        _autoCollapse = sp.getBoolean(KEY_AUTO_COLLAPSE, true)
        _pollIntervalMs = sp.getLong(KEY_POLL_MS, 1000L).coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        _pingIntervalMs = sp.getLong(KEY_PING_MS, 2000L).coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        _pingHost = (sp.getString(KEY_PING_HOST, "8.8.8.8") ?: "8.8.8.8").trim().ifEmpty { "8.8.8.8" }
        _pingMode = PingMode.fromCode(sp.getInt(KEY_PING_MODE, PingMode.AUTO.code))
        _thermalSensor = (sp.getString(KEY_THERMAL_SENSOR, "socd") ?: "socd").trim().ifEmpty { "socd" }
        _globalX = sp.getInt(KEY_GLOBAL_X, DEFAULT_X)
        _globalY = sp.getInt(KEY_GLOBAL_Y, DEFAULT_Y)
        _globalLayout = LayoutMode.fromCode(sp.getInt(KEY_GLOBAL_LAYOUT, LayoutMode.VERTICAL.code))
            ?: LayoutMode.VERTICAL

        val checked = sp.getBoolean(KEY_DIRECT_THERMAL_CHECKED, false)
        val savedFp = sp.getString(KEY_DIRECT_THERMAL_FP, "")
        val savedSensor = sp.getString(KEY_DIRECT_THERMAL_SENSOR, "")
        val savedPath = sp.getString(KEY_DIRECT_THERMAL_PATH, "").orEmpty()
        if (checked && savedFp == Build.FINGERPRINT && savedSensor == _thermalSensor) {
            directThermalPath = savedPath
            directThermalState = if (savedPath.isNotEmpty()) 1 else 0
        } else {
            directThermalPath = ""
            directThermalState = -1
        }

        val rules = loadRulesFromDisk()
        cachedRules = rules
        cachedEnabledPackages = rules.values.asSequence()
            .filter { it.enabled }
            .map { it.packageName }
            .toSet()
    }

    fun setDirectThermalResult(sensorName: String, path: String?) {
        val cleanPath = path.orEmpty()
        directThermalPath = cleanPath
        directThermalState = if (cleanPath.isNotEmpty()) 1 else 0
        sp.edit()
            .putBoolean(KEY_DIRECT_THERMAL_CHECKED, true)
            .putString(KEY_DIRECT_THERMAL_FP, Build.FINGERPRINT)
            .putString(KEY_DIRECT_THERMAL_SENSOR, sensorName)
            .putString(KEY_DIRECT_THERMAL_PATH, cleanPath)
            .apply()
    }

    fun addChangeListener(listener: (PrefChange) -> Unit) {
        listeners.add(listener)
    }

    fun removeChangeListener(listener: (PrefChange) -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyChanged(type: PrefChange) {
        listeners.forEach { it(type) }
    }

    var metricOrder: List<MetricType>
        get() = cachedMetricOrder
        set(value) {
            val copy = value.toList()
            if (copy == cachedMetricOrder) return
            cachedMetricOrder = copy
            cachedActiveMetrics = copy.filter { cachedEnabledMap[it] == true }
            sp.edit().putString(KEY_METRIC_ORDER, copy.joinToString(",") { it.id }).apply()
            notifyChanged(PrefChange.LAYOUT_OR_METRICS)
        }

    fun isMetricEnabled(metric: MetricType): Boolean = cachedEnabledMap[metric] == true

    fun setMetricEnabled(metric: MetricType, enabled: Boolean) {
        if (cachedEnabledMap[metric] == enabled) return
        val newMap = EnumMap<MetricType, Boolean>(MetricType::class.java)
        newMap.putAll(cachedEnabledMap)
        newMap[metric] = enabled
        cachedEnabledMap = newMap
        cachedActiveMetrics = cachedMetricOrder.filter { newMap[it] == true }
        sp.edit().putBoolean(KEY_METRIC_ENABLED + metric.id, enabled).apply()
        notifyChanged(PrefChange.LAYOUT_OR_METRICS)
    }

    fun activeMetrics(): List<MetricType> = cachedActiveMetrics

    var bgColor: Int
        get() = _bgColor
        set(value) {
            if (_bgColor == value) return
            _bgColor = value
            sp.edit().putInt(KEY_BG_COLOR, value).apply()
            notifyChanged(PrefChange.APPEARANCE)
        }

    var bgAlpha: Int
        get() = _bgAlpha
        set(value) {
            val clamped = value.coerceIn(0, 100)
            if (_bgAlpha == clamped) return
            _bgAlpha = clamped
            sp.edit().putInt(KEY_BG_ALPHA, clamped).apply()
            notifyChanged(PrefChange.APPEARANCE)
        }

    var contentAlpha: Int
        get() = _contentAlpha
        set(value) {
            val clamped = value.coerceIn(10, 100)
            if (_contentAlpha == clamped) return
            _contentAlpha = clamped
            sp.edit().putInt(KEY_CONTENT_ALPHA, clamped).apply()
            notifyChanged(PrefChange.APPEARANCE)
        }

    var showBorder: Boolean
        get() = _showBorder
        set(value) {
            if (_showBorder == value) return
            _showBorder = value
            sp.edit().putBoolean(KEY_SHOW_BORDER, value).apply()
            notifyChanged(PrefChange.APPEARANCE)
        }

    var borderColor: Int
        get() = _borderColor
        set(value) {
            if (_borderColor == value) return
            _borderColor = value
            sp.edit().putInt(KEY_BORDER_COLOR, value).apply()
            notifyChanged(PrefChange.APPEARANCE)
        }

    var scale: Float
        get() = _scale
        set(value) {
            val clamped = value.coerceIn(0.1f, 3.0f)
            if (_scale == clamped) return
            _scale = clamped
            sp.edit().putFloat(KEY_SCALE, clamped).apply()
            notifyChanged(PrefChange.LAYOUT_OR_METRICS)
        }

    var narrowMode: Boolean
        get() = _narrowMode
        set(value) {
            if (_narrowMode == value) return
            _narrowMode = value
            sp.edit().putBoolean(KEY_NARROW_MODE, value).apply()
            notifyChanged(PrefChange.LAYOUT_OR_METRICS)
        }

    var isPinned: Boolean
        get() = _isPinned
        set(value) {
            if (_isPinned == value) return
            _isPinned = value
            sp.edit().putBoolean(KEY_PINNED, value).apply()
            notifyChanged(PrefChange.PIN)
        }

    var autoCollapse: Boolean
        get() = _autoCollapse
        set(value) {
            if (_autoCollapse == value) return
            _autoCollapse = value
            sp.edit().putBoolean(KEY_AUTO_COLLAPSE, value).apply()
            notifyChanged(PrefChange.AUTO_COLLAPSE)
        }

    var pollIntervalMs: Long
        get() = _pollIntervalMs
        set(value) {
            val clamped = value.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
            if (_pollIntervalMs == clamped) return
            _pollIntervalMs = clamped
            sp.edit().putLong(KEY_POLL_MS, clamped).apply()
            notifyChanged(PrefChange.TELEMETRY)
        }

    var pingIntervalMs: Long
        get() = _pingIntervalMs
        set(value) {
            val clamped = value.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
            if (_pingIntervalMs == clamped) return
            _pingIntervalMs = clamped
            sp.edit().putLong(KEY_PING_MS, clamped).apply()
            notifyChanged(PrefChange.TELEMETRY)
        }

    var pingHost: String
        get() = _pingHost
        set(value) {
            val clean = value.trim().ifEmpty { "8.8.8.8" }
            if (_pingHost == clean) return
            _pingHost = clean
            sp.edit().putString(KEY_PING_HOST, clean).apply()
            notifyChanged(PrefChange.TELEMETRY)
        }

    var pingMode: PingMode
        get() = _pingMode
        set(value) {
            if (_pingMode == value) return
            _pingMode = value
            sp.edit().putInt(KEY_PING_MODE, value.code).apply()
            notifyChanged(PrefChange.TELEMETRY)
        }

    var thermalSensor: String
        get() = _thermalSensor
        set(value) {
            val clean = value.trim().ifEmpty { "socd" }
            if (_thermalSensor == clean) return
            _thermalSensor = clean
            directThermalPath = ""
            directThermalState = -1
            sp.edit()
                .putString(KEY_THERMAL_SENSOR, clean)
                .putBoolean(KEY_DIRECT_THERMAL_CHECKED, false)
                .apply()
            notifyChanged(PrefChange.TELEMETRY)
        }

    var globalX: Int
        get() = _globalX
        set(value) {
            if (_globalX == value) return
            _globalX = value
            sp.edit().putInt(KEY_GLOBAL_X, value).apply()
        }

    var globalY: Int
        get() = _globalY
        set(value) {
            if (_globalY == value) return
            _globalY = value
            sp.edit().putInt(KEY_GLOBAL_Y, value).apply()
        }

    var globalLayout: LayoutMode
        get() = _globalLayout
        set(value) {
            if (_globalLayout == value) return
            _globalLayout = value
            sp.edit().putInt(KEY_GLOBAL_LAYOUT, value.code).apply()
            notifyChanged(PrefChange.LAYOUT_OR_METRICS)
        }

    private fun loadRulesFromDisk(): Map<String, AppRule> {
        val map = HashMap<String, AppRule>()
        val raw = sp.getString(KEY_APP_RULES, null) ?: return map
        runCatching {
            val root = JSONObject(raw)
            val keys = root.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val obj = root.getJSONObject(pkg)
                val layoutCode = if (obj.has("layout")) obj.optInt("layout", -1) else -1
                map[pkg] = AppRule(
                    packageName = pkg,
                    enabled = obj.optBoolean("enabled", false),
                    x = obj.optInt("x", DEFAULT_X),
                    y = obj.optInt("y", DEFAULT_Y),
                    layoutMode = LayoutMode.fromCode(layoutCode)
                )
            }
        }
        return map
    }

    private fun persistRules(map: Map<String, AppRule>, updateEnabledSet: Boolean) {
        cachedRules = map
        if (updateEnabledSet) {
            cachedEnabledPackages = map.values.asSequence()
                .filter { it.enabled }
                .map { it.packageName }
                .toSet()
        }
        val root = JSONObject()
        map.forEach { (pkg, r) ->
            val obj = JSONObject()
                .put("enabled", r.enabled)
                .put("x", r.x)
                .put("y", r.y)
            if (r.layoutMode != null) obj.put("layout", r.layoutMode.code)
            root.put(pkg, obj)
        }
        sp.edit().putString(KEY_APP_RULES, root.toString()).apply()
    }

    fun getAppRule(pkg: String?): AppRule? {
        if (pkg.isNullOrEmpty()) return null
        return cachedRules[pkg]
    }

    fun getEnabledAppPackages(): Set<String> = cachedEnabledPackages

    fun setAppEnabled(pkg: String, enabled: Boolean) {
        val existing = cachedRules[pkg]
        if (existing?.enabled == enabled) return
        val map = HashMap(cachedRules)
        map[pkg] = (existing ?: AppRule(packageName = pkg)).copy(enabled = enabled)
        persistRules(map, updateEnabledSet = true)
        notifyChanged(PrefChange.APP_RULES)
    }

    fun savePosition(pkg: String?, x: Int, y: Int) {
        if (pkg.isNullOrEmpty()) {
            globalX = x
            globalY = y
            return
        }
        val existing = cachedRules[pkg]
        if (existing != null && existing.x == x && existing.y == y) return
        val map = HashMap(cachedRules)
        map[pkg] = (existing ?: AppRule(packageName = pkg)).copy(x = x, y = y)
        persistRules(map, updateEnabledSet = false)
    }

    fun resetAllPositions() {
        _globalX = DEFAULT_X
        _globalY = DEFAULT_Y
        sp.edit()
            .putInt(KEY_GLOBAL_X, DEFAULT_X)
            .putInt(KEY_GLOBAL_Y, DEFAULT_Y)
            .apply()
        if (cachedRules.isNotEmpty()) {
            val map = HashMap<String, AppRule>(cachedRules.size)
            cachedRules.forEach { (pkg, r) ->
                map[pkg] = r.copy(x = DEFAULT_X, y = DEFAULT_Y)
            }
            persistRules(map, updateEnabledSet = false)
        }
        notifyChanged(PrefChange.RESET_POSITION)
    }

    fun saveLayout(pkg: String?, layout: LayoutMode) {
        if (pkg.isNullOrEmpty()) {
            globalLayout = layout
            return
        }
        val existing = cachedRules[pkg]
        if (existing?.layoutMode == layout) return
        val map = HashMap(cachedRules)
        map[pkg] = (existing ?: AppRule(packageName = pkg)).copy(layoutMode = layout)
        persistRules(map, updateEnabledSet = false)
        notifyChanged(PrefChange.LAYOUT_OR_METRICS)
    }
}