package com.perfx.monitor.overlay

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.perfx.monitor.R
import com.perfx.monitor.data.LayoutMode
import com.perfx.monitor.data.MetricType
import com.perfx.monitor.data.Prefs
import com.perfx.monitor.ui.MainActivity

class QuickMenuPopup(
    context: Context,
    private val currentLayoutProvider: () -> LayoutMode,
    private val onLayoutSelected: (LayoutMode) -> Unit,
    private val onPinToggle: () -> Unit,
    private val onHideWidget: () -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    companion object {
        private val COLOR_MENU_BG = Color.parseColor("#EE111520")
        private val COLOR_MENU_STROKE = Color.parseColor("#4064B5F6")
        private val COLOR_CLOSE = Color.parseColor("#AAB4C4")
        private val COLOR_LABEL = Color.parseColor("#C2CCDC")
        private val COLOR_ACTION_BG = Color.parseColor("#243044")
        private val COLOR_CHIP_ACTIVE_BG = Color.parseColor("#64B5F6")
        private val COLOR_CHIP_ACTIVE_FG = Color.parseColor("#0D1220")
        private val COLOR_CHIP_IDLE_BG = Color.parseColor("#1E2838")
        private val COLOR_CHIP_IDLE_FG = Color.parseColor("#CBD5E1")
        private val COLOR_SWATCH_STROKE = Color.parseColor("#66FFFFFF")
        private val PRESET_COLORS = intArrayOf(
            Color.parseColor("#0D1220"),
            Color.parseColor("#000000"),
            Color.parseColor("#FFFFFF"),
            Color.parseColor("#96E072"),
            Color.parseColor("#D9783B"),
            Color.parseColor("#26547C")
        )
    }

    private val d = context.resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d).toInt()

    init {
        orientation = VERTICAL
        setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        background = GradientDrawable().apply {
            setColor(COLOR_MENU_BG)
            cornerRadius = dp(18f).toFloat()
            setStroke(dp(1f), COLOR_MENU_STROKE)
        }

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(context).apply {
            text = context.getString(R.string.app_name)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(context).apply {
            text = "✕"
            setTextColor(COLOR_CLOSE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(10f), dp(2f), dp(4f), dp(2f))
            setOnClickListener { onClose() }
        })
        addView(header)

        val metricsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            }
        }
        MetricType.entries.forEach { metric ->
            val chip = TextView(context).apply {
                text = metric.label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(3f)
                }
                setOnClickListener {
                    val next = !Prefs.isMetricEnabled(metric)
                    if (!next && Prefs.activeMetrics().size <= 1) return@setOnClickListener
                    Prefs.setMetricEnabled(metric, next)
                    updateChip(this, next)
                }
            }
            updateChip(chip, Prefs.isMetricEnabled(metric))
            metricsRow.addView(chip)
        }
        addView(metricsRow)

        val bgAlphaLabel = makeLabel(context.getString(R.string.label_bg_alpha, Prefs.bgAlpha))
        addView(bgAlphaLabel)
        addView(SeekBar(context).apply {
            max = 100
            progress = Prefs.bgAlpha
            setOnSeekBarChangeListener(simpleSeek { p ->
                Prefs.bgAlpha = p
                bgAlphaLabel.text = context.getString(R.string.label_bg_alpha, p)
            })
        })

        val contentLabel = makeLabel(context.getString(R.string.label_content_alpha, Prefs.contentAlpha))
        addView(contentLabel)
        addView(SeekBar(context).apply {
            max = 90
            progress = (Prefs.contentAlpha - 10).coerceIn(0, 90)
            setOnSeekBarChangeListener(simpleSeek { p ->
                val valPct = p + 10
                Prefs.contentAlpha = valPct
                contentLabel.text = context.getString(R.string.label_content_alpha, valPct)
            })
        })

        val colorsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8f)
            }
        }
        PRESET_COLORS.forEach { colorInt ->
            colorsRow.addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorInt)
                    setStroke(dp(1f), COLOR_SWATCH_STROKE)
                }
                layoutParams = LayoutParams(dp(26f), dp(26f)).apply { marginEnd = dp(10f) }
                setOnClickListener { Prefs.bgColor = colorInt }
            })
        }
        addView(colorsRow)

        val layoutRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            }
        }
        val cur = currentLayoutProvider()
        LayoutMode.entries.forEach { mode ->
            val btn = TextView(context).apply {
                text = context.getString(
                    when (mode) {
                        LayoutMode.VERTICAL -> R.string.layout_vertical_short
                        LayoutMode.HORIZONTAL -> R.string.layout_horizontal_short
                        LayoutMode.SQUARE -> R.string.layout_square_short
                    }
                )
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4f) }
                setOnClickListener {
                    onLayoutSelected(mode)
                    onClose()
                }
            }
            updateChip(btn, mode == cur)
            layoutRow.addView(btn)
        }
        addView(layoutRow)

        val narrowChip = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
            }
            setOnClickListener {
                val next = !Prefs.narrowMode
                Prefs.narrowMode = next
                text = context.getString(if (next) R.string.narrow_on else R.string.narrow_off)
                updateChip(this, next)
            }
        }
        val narrowOn = Prefs.narrowMode
        narrowChip.text = context.getString(if (narrowOn) R.string.narrow_on else R.string.narrow_off)
        updateChip(narrowChip, narrowOn)
        addView(narrowChip)

        val actions = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            }
        }
        actions.addView(
            makeActionButton(context.getString(if (Prefs.isPinned) R.string.quick_unpin else R.string.quick_pin)) {
                onPinToggle()
                onClose()
            }
        )
        actions.addView(makeActionButton(context.getString(R.string.quick_hide)) {
            onHideWidget()
            onClose()
        })
        actions.addView(makeActionButton(context.getString(R.string.quick_more)) {
            context.startActivity(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            onClose()
        })
        addView(actions)
    }

    private fun makeLabel(text: String) = TextView(context).apply {
        this.text = text
        setTextColor(COLOR_LABEL)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setPadding(0, dp(8f), 0, dp(2f))
    }

    private fun makeActionButton(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        background = GradientDrawable().apply {
            setColor(COLOR_ACTION_BG)
            cornerRadius = dp(10f).toFloat()
        }
        layoutParams = LayoutParams(0, dp(36f), 1f).apply { marginEnd = dp(4f) }
        setPadding(dp(4f), 0, dp(4f), 0)
        setOnClickListener { onClick() }
    }

    private fun updateChip(tv: TextView, active: Boolean) {
        tv.setTextColor(if (active) COLOR_CHIP_ACTIVE_FG else COLOR_CHIP_IDLE_FG)
        tv.background = GradientDrawable().apply {
            setColor(if (active) COLOR_CHIP_ACTIVE_BG else COLOR_CHIP_IDLE_BG)
            cornerRadius = dp(8f).toFloat()
        }
    }

    private fun simpleSeek(onProgress: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onProgress(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }
}