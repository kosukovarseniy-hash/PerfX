package com.perfx.monitor.data

import android.graphics.Color

object MetricStyle {
    val COLOR_GREEN = Color.parseColor("#4CD964")
    val COLOR_BLUE = Color.parseColor("#64B5F6")
    val COLOR_YELLOW = Color.parseColor("#E5C542")
    val COLOR_RED = Color.parseColor("#EF443A")
    val COLOR_LABEL = Color.parseColor("#6B7D95")
    val COLOR_TRACK = Color.parseColor("#4D324158")

    private val INT_TEXT = Array(501) { it.toString() }
    private val PERCENT_TEXT = Array(101) { "$it%" }
    private val TEMP_TEXT = Array(151) { "$it °C" }
    private val PING_TEXT = Array(501) { if (it < 10) "$it ms" else it.toString() }

    private fun intText(v: Int): String = if (v in INT_TEXT.indices) INT_TEXT[v] else v.toString()

    class RenderedMetric(
        var valueText: String = "--",
        var color: Int = COLOR_RED,
        var progress: Float = 0f
    )

    fun renderInto(
        metric: MetricType,
        value: Int,
        refreshHz: Int,
        narrowMode: Boolean,
        out: RenderedMetric
    ) {
        if (value < 0) {
            out.valueText = "--"
            out.color = COLOR_RED
            out.progress = 0f
            return
        }

        when (metric) {
            MetricType.FPS -> {
                val maxHz = if (refreshHz >= 90) 120f else 60f
                out.valueText = intText(value)
                out.color = if (value < 30) COLOR_RED else COLOR_BLUE
                out.progress = (value / maxHz).coerceIn(0f, 1f)
            }

            MetricType.CPU -> {
                val v = value.coerceIn(0, 100)
                out.valueText = if (narrowMode) intText(v) else PERCENT_TEXT[v]
                out.color = when {
                    v <= 35 -> COLOR_GREEN
                    v <= 75 -> COLOR_BLUE
                    v <= 90 -> COLOR_YELLOW
                    else -> COLOR_RED
                }
                out.progress = v / 100f
            }

            MetricType.GPU -> {
                val v = value.coerceIn(0, 100)
                out.valueText = if (narrowMode) intText(v) else PERCENT_TEXT[v]
                out.color = when {
                    v <= 30 -> COLOR_GREEN
                    v <= 80 -> COLOR_BLUE
                    v <= 95 -> COLOR_YELLOW
                    else -> COLOR_RED
                }
                out.progress = v / 100f
            }

            MetricType.TEMP -> {
                out.valueText = when {
                    narrowMode -> intText(value)
                    value in TEMP_TEXT.indices -> TEMP_TEXT[value]
                    else -> "$value °C"
                }
                out.color = when {
                    value <= 36 -> COLOR_BLUE
                    value <= 39 -> COLOR_YELLOW
                    else -> COLOR_RED
                }
                out.progress = ((value - 10f) / 35f).coerceIn(0f, 1f)
            }

            MetricType.SOCD -> {
                out.valueText = when {
                    narrowMode -> intText(value)
                    value in TEMP_TEXT.indices -> TEMP_TEXT[value]
                    else -> "$value °C"
                }
                out.color = when {
                    value <= 58 -> COLOR_BLUE
                    value <= 74 -> COLOR_YELLOW
                    else -> COLOR_RED
                }
                out.progress = (value / 80f).coerceIn(0f, 1f)
            }

            MetricType.RAM -> {
                val v = value.coerceIn(0, 100)
                out.valueText = if (narrowMode) intText(v) else PERCENT_TEXT[v]
                out.color = when {
                    v <= 40 -> COLOR_GREEN
                    v <= 75 -> COLOR_BLUE
                    v <= 90 -> COLOR_YELLOW
                    else -> COLOR_RED
                }
                out.progress = v / 100f
            }

            MetricType.PING -> {
                out.valueText = when {
                    narrowMode -> intText(value)
                    value in PING_TEXT.indices -> PING_TEXT[value]
                    else -> value.toString()
                }
                out.color = when {
                    value <= 50 -> COLOR_GREEN
                    value <= 130 -> COLOR_BLUE
                    value <= 199 -> COLOR_YELLOW
                    else -> COLOR_RED
                }
                out.progress = (value / 200f).coerceIn(0f, 1f)
            }
        }
    }
}