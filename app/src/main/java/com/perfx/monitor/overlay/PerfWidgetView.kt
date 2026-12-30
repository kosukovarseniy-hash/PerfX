package com.perfx.monitor.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.perfx.monitor.data.LayoutMode
import com.perfx.monitor.data.MetricStyle
import com.perfx.monitor.data.MetricType
import com.perfx.monitor.data.Prefs
import com.perfx.monitor.data.TelemetrySnapshot
import kotlin.math.roundToInt

class PerfWidgetView(context: Context) : FrameLayout(context) {

    companion object {
        private val TF_LABEL: Typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        private val TF_VALUE: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private class MetricBarView(
        context: Context,
        private val horizontal: Boolean,
        private val minFillPx: Float
    ) : View(context) {
        private val trackPaint = Paint().apply { color = MetricStyle.COLOR_TRACK }
        private val fillPaint = Paint()
        private var progress = 0f
        private var lastFillPx = -1f

        fun update(newProgress: Float, newColor: Int) {
            val size = if (horizontal) width else height
            val fillPx = if (newProgress > 0f && size > 0) {
                (size * newProgress).coerceAtLeast(minFillPx).coerceAtMost(size.toFloat())
            } else 0f

            if (fillPaint.color == newColor && progress == newProgress && lastFillPx == fillPx) return
            fillPaint.color = newColor
            progress = newProgress
            lastFillPx = fillPx
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawRect(0f, 0f, w, h, trackPaint)
            if (progress <= 0f) return
            if (horizontal) {
                val fw = (w * progress).coerceAtLeast(minFillPx).coerceAtMost(w)
                canvas.drawRect(0f, 0f, fw, h, fillPaint)
            } else {
                val fh = (h * progress).coerceAtLeast(minFillPx).coerceAtMost(h)
                canvas.drawRect(0f, h - fh, w, h, fillPaint)
            }
        }
    }

    private class MetricCell(
        val metric: MetricType,
        val root: LinearLayout,
        val bar: MetricBarView,
        val textCol: LinearLayout?,
        val valueView: TextView,
        var lastRawValue: Int = Int.MIN_VALUE,
        var lastRefreshHz: Int = -1,
        var lastValueText: String = "",
        var lastColor: Int = 0
    )

    private val container = LinearLayout(context)
    private val bgDrawable = GradientDrawable()
    private val cells = ArrayList<MetricCell>(MetricType.entries.size)
    private val renderOut = MetricStyle.RenderedMetric()

    private var currentLayout = LayoutMode.VERTICAL
    private var currentCollapsed = false
    private var currentNarrow = false
    private var lastSnapshot = TelemetrySnapshot()

    private val baseDensity = context.resources.displayMetrics.density
    private var scale = 1f
    private var hitPadX = 0

    var onContentShrank: (() -> Unit)? = null

    init {
        background = null
        container.background = bgDrawable
        addView(container, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        rebuild()
    }

    private fun dp(v: Float): Int = (v * baseDensity * scale).roundToInt().coerceAtLeast(1)

    fun getHitPadX(): Int = hitPadX

    fun setDisplayState(layoutMode: LayoutMode, collapsed: Boolean) {
        if (currentLayout == layoutMode && currentCollapsed == collapsed) return
        currentLayout = layoutMode
        currentCollapsed = collapsed
        rebuild()
        updateSnapshot(lastSnapshot)
    }

    fun applyStyleAndRebuild(layoutMode: LayoutMode, collapsed: Boolean) {
        currentLayout = layoutMode
        currentCollapsed = collapsed
        rebuild()
        updateSnapshot(lastSnapshot)
    }

    fun applyAppearanceOnly() {
        val alphaInt = ((Prefs.bgAlpha / 100f) * 255f).roundToInt().coerceIn(0, 255)
        bgDrawable.setColor(ColorUtils.setAlphaComponent(Prefs.bgColor, alphaInt))

        val cornerDp = if (currentCollapsed) 6f else 7f
        bgDrawable.cornerRadius = dp(cornerDp).toFloat()

        if (Prefs.showBorder) {
            val borderAlpha = if (currentCollapsed) 220 else 185
            bgDrawable.setStroke(
                dp(1.2f),
                ColorUtils.setAlphaComponent(Prefs.borderColor, borderAlpha)
            )
        } else {
            bgDrawable.setStroke(0, Color.TRANSPARENT)
        }

        container.alpha = Prefs.contentAlpha / 100f
    }

    private fun rebuild() {
        scale = Prefs.scale
        currentNarrow = Prefs.narrowMode
        container.removeAllViews()
        cells.clear()

        hitPadX = if (!currentCollapsed) 0 else if (currentLayout == LayoutMode.VERTICAL) dp(11f) else dp(8f)
        setPadding(hitPadX, 0, hitPadX, 0)

        val active = Prefs.activeMetrics().ifEmpty { listOf(MetricType.FPS) }
        val padH = if (currentCollapsed) dp(3.5f) else dp(4f)
        val padV = if (currentCollapsed) dp(4.5f) else dp(5f)
        container.setPadding(padH, padV, padH, padV)

        val gap = if (currentCollapsed) dp(4f) else dp(5.5f)

        when (currentLayout) {
            LayoutMode.VERTICAL -> {
                container.orientation = LinearLayout.VERTICAL
                for (idx in active.indices) {
                    val cell = createCell(active[idx], horizontalBar = false)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = if (idx == 0) 0 else gap }
                    container.addView(cell.root, lp)
                    cells.add(cell)
                }
            }

            LayoutMode.HORIZONTAL -> {
                container.orientation = LinearLayout.HORIZONTAL
                for (idx in active.indices) {
                    val cell = createCell(active[idx], horizontalBar = true)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = if (idx == 0) 0 else dp(7f) }
                    container.addView(cell.root, lp)
                    cells.add(cell)
                }
            }

            LayoutMode.SQUARE -> {
                container.orientation = LinearLayout.VERTICAL
                var rowLayout: LinearLayout? = null
                for (idx in active.indices) {
                    if (idx % 2 == 0) {
                        rowLayout = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                        }
                        val rowLp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = if (idx == 0) 0 else gap }
                        container.addView(rowLayout, rowLp)
                    }
                    val cell = createCell(active[idx], horizontalBar = true)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = if (idx % 2 == 0) 0 else dp(7f) }
                    rowLayout?.addView(cell.root, lp)
                    cells.add(cell)
                }
            }
        }

        applyAppearanceOnly()
    }

    private fun createCell(metric: MetricType, horizontalBar: Boolean): MetricCell {
        val cellRoot = LinearLayout(context).apply {
            orientation = if (horizontalBar && !currentCollapsed) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (horizontalBar) Gravity.START else Gravity.CENTER_VERTICAL
        }

        val bar = MetricBarView(context, horizontal = horizontalBar, minFillPx = dp(2f).toFloat())
        if (horizontalBar) {
            val w = dp(if (currentCollapsed) 26f else 44f)
            val h = dp(3.5f)
            bar.layoutParams = LinearLayout.LayoutParams(w, h).apply {
                if (!currentCollapsed) topMargin = dp(2f)
            }
        } else {
            bar.layoutParams = LinearLayout.LayoutParams(dp(3.5f), dp(29f))
        }

        val valueView = TextView(context).apply {
            text = "--"
            setTextColor(MetricStyle.COLOR_BLUE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, (13.5f * baseDensity * scale).coerceAtLeast(1f))
            typeface = TF_VALUE
            includeFontPadding = false
            maxLines = 1
        }

        if (!currentCollapsed) {
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = if (!horizontalBar) {
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(29f)
                    ).apply { leftMargin = dp(3.5f) }
                } else {
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
            }
            val labelView = TextView(context).apply {
                text = metric.displayLabel(currentNarrow)
                setTextColor(MetricStyle.COLOR_LABEL)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, (10.5f * baseDensity * scale).coerceAtLeast(1f))
                typeface = TF_LABEL
                includeFontPadding = false
                maxLines = 1
            }
            textCol.addView(labelView)
            textCol.addView(valueView)

            if (horizontalBar) {
                cellRoot.addView(textCol)
                cellRoot.addView(bar)
            } else {
                cellRoot.addView(bar)
                cellRoot.addView(textCol)
            }
            return MetricCell(metric, cellRoot, bar, textCol, valueView)
        } else {
            cellRoot.addView(bar)
            return MetricCell(metric, cellRoot, bar, null, valueView)
        }
    }

    fun updateSnapshot(snapshot: TelemetrySnapshot) {
        lastSnapshot = snapshot
        var anyShrank = false
        val count = cells.size

        for (i in 0 until count) {
            val cell = cells[i]
            val metric = cell.metric
            val raw = snapshot.valueFor(metric)
            val hz = if (metric == MetricType.FPS) snapshot.refreshHz else 0
            if (cell.lastRawValue == raw && cell.lastRefreshHz == hz) continue

            cell.lastRawValue = raw
            cell.lastRefreshHz = hz

            MetricStyle.renderInto(metric, raw, snapshot.refreshHz, currentNarrow, renderOut)
            val newText = renderOut.valueText
            if (cell.lastValueText != newText) {
                if (newText.length < cell.lastValueText.length) {
                    anyShrank = true
                    cell.valueView.forceLayout()
                    cell.textCol?.forceLayout()
                    cell.root.forceLayout()
                }
                cell.lastValueText = newText
                cell.valueView.text = newText
            }
            val newColor = renderOut.color
            if (cell.lastColor != newColor) {
                cell.lastColor = newColor
                cell.valueView.setTextColor(newColor)
            }
            cell.bar.update(renderOut.progress, newColor)
        }

        if (anyShrank) {
            container.forceLayout()
            forceLayout()
            requestLayout()
            onContentShrank?.invoke()
        }
    }
}