package com.perfx.monitor.data

enum class MetricType(val id: String, val label: String, val narrowLabel: String) {
    FPS("FPS", "FPS", "FPS"),
    CPU("CPU", "CPU", "CPU"),
    GPU("GPU", "GPU", "GPU"),
    TEMP("TEMP", "TEMP", "T1"),
    SOCD("SOCD", "SOCD", "T2"),
    RAM("RAM", "RAM", "RAM"),
    PING("PING", "PING", "RTT");

    fun displayLabel(narrow: Boolean): String = if (narrow) narrowLabel else label

    companion object {
        fun fromId(id: String): MetricType? = entries.firstOrNull { it.id == id }
    }
}

enum class LayoutMode(val code: Int, val title: String) {
    VERTICAL(0, "Вертикальный"),
    HORIZONTAL(1, "Горизонтальный"),
    SQUARE(2, "Квадрат");

    companion object {
        fun fromCode(code: Int): LayoutMode? = entries.firstOrNull { it.code == code }
    }
}

enum class PingMode(val code: Int) {
    AUTO(0),
    TCP(1),
    HTTP(2);

    companion object {
        fun fromCode(code: Int): PingMode = entries.firstOrNull { it.code == code } ?: AUTO
    }
}

data class AppRule(
    val packageName: String,
    val enabled: Boolean = false,
    val x: Int = 24,
    val y: Int = 260,
    val layoutMode: LayoutMode? = null
)

data class TelemetrySnapshot(
    val fps: Int = -1,
    val cpu: Int = -1,
    val gpu: Int = -1,
    val batteryTemp: Int = -1,
    val socdTemp: Int = -1,
    val ram: Int = -1,
    val pingMs: Int = -1,
    val refreshHz: Int = 120
) {
    fun valueFor(metric: MetricType): Int = when (metric) {
        MetricType.FPS -> fps
        MetricType.CPU -> cpu
        MetricType.GPU -> gpu
        MetricType.TEMP -> batteryTemp
        MetricType.SOCD -> socdTemp
        MetricType.RAM -> ram
        MetricType.PING -> pingMs
    }
}