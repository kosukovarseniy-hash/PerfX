package com.perfx.monitor.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.perfx.monitor.R
import com.perfx.monitor.databinding.DialogColorPickerBinding

object ColorPickerDialog {

    private val PRESETS = intArrayOf(
        Color.parseColor("#0D1220"),
        Color.parseColor("#000000"),
        Color.parseColor("#FFFFFF"),
        Color.parseColor("#4A8FE7"),
        Color.parseColor("#96E072"),
        Color.parseColor("#D9783B"),
        Color.parseColor("#EF443A")
    )

    fun show(
        context: Context,
        title: String,
        initialColor: Int,
        onSelected: (Int) -> Unit
    ) {
        val binding = DialogColorPickerBinding.inflate(LayoutInflater.from(context))
        val d = context.resources.displayMetrics.density
        var currentColor = Color.rgb(
            Color.red(initialColor),
            Color.green(initialColor),
            Color.blue(initialColor)
        )
        var updating = false

        val previewDrawable = GradientDrawable().apply {
            cornerRadius = 12f * d
            setStroke((1.5f * d).toInt(), Color.parseColor("#66FFFFFF"))
        }
        binding.viewPreview.background = previewDrawable

        fun updatePreview(updateHex: Boolean, updateSliders: Boolean) {
            updating = true
            val r = Color.red(currentColor)
            val g = Color.green(currentColor)
            val b = Color.blue(currentColor)

            previewDrawable.setColor(currentColor)
            binding.tvR.text = "R: $r"
            binding.tvG.text = "G: $g"
            binding.tvB.text = "B: $b"

            if (updateSliders) {
                binding.seekR.progress = r
                binding.seekG.progress = g
                binding.seekB.progress = b
            }
            if (updateHex) {
                val hex = String.format("#%02X%02X%02X", r, g, b)
                binding.etHex.setText(hex)
                binding.etHex.setSelection(hex.length)
            }
            updating = false
        }

        val sliderListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updating) return
                currentColor = Color.rgb(
                    binding.seekR.progress,
                    binding.seekG.progress,
                    binding.seekB.progress
                )
                updatePreview(updateHex = true, updateSliders = false)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }

        binding.seekR.setOnSeekBarChangeListener(sliderListener)
        binding.seekG.setOnSeekBarChangeListener(sliderListener)
        binding.seekB.setOnSeekBarChangeListener(sliderListener)

        binding.etHex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (updating) return
                val raw = s?.toString()?.trim().orEmpty()
                val normalized = if (raw.startsWith("#")) raw else "#$raw"
                if (normalized.length == 7) {
                    runCatching { Color.parseColor(normalized) }.getOrNull()?.let { parsed ->
                        currentColor = parsed
                        updatePreview(updateHex = false, updateSliders = true)
                    }
                }
            }
        })

        PRESETS.forEach { presetColor ->
            binding.presetsContainer.addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(presetColor)
                    setStroke((1f * d).toInt(), Color.parseColor("#66FFFFFF"))
                }
                layoutParams = LinearLayout.LayoutParams((30 * d).toInt(), (30 * d).toInt()).apply {
                    marginEnd = (10 * d).toInt()
                }
                setOnClickListener {
                    currentColor = presetColor
                    updatePreview(updateHex = true, updateSliders = true)
                }
            })
        }

        updatePreview(updateHex = true, updateSliders = true)

        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(binding.root)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_apply) { _, _ -> onSelected(currentColor) }
            .show()
    }
}