package com.perfx.monitor.ui

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.perfx.monitor.R
import com.perfx.monitor.data.MetricType
import com.perfx.monitor.data.Prefs
import com.perfx.monitor.databinding.ItemMetricOrderBinding
import java.util.Collections

class MetricOrderAdapter(
    private val items: MutableList<MetricType>,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
) : RecyclerView.Adapter<MetricOrderAdapter.VH>() {

    class VH(val binding: ItemMetricOrderBinding) : RecyclerView.ViewHolder(binding.root)

    private var orderDirty = false

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemMetricOrderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = items.size

    @SuppressLint("ClickableViewAccessibility")
    override fun onBindViewHolder(holder: VH, position: Int) {
        val metric = items[position]
        val ctx = holder.itemView.context
        with(holder.binding) {
            tvMetricName.text = metric.label
            tvMetricHint.text = ctx.getString(metricDescriptionRes(metric))
            switchMetric.setOnCheckedChangeListener(null)
            switchMetric.isChecked = Prefs.isMetricEnabled(metric)
            switchMetric.setOnCheckedChangeListener { buttonView, isChecked ->
                if (!isChecked && Prefs.activeMetrics().size <= 1) {
                    buttonView.isChecked = true
                    return@setOnCheckedChangeListener
                }
                Prefs.setMetricEnabled(metric, isChecked)
            }
            ivDrag.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag(holder)
                }
                false
            }
        }
    }

    fun moveItem(from: Int, to: Int) {
        if (from == to || from !in items.indices || to !in items.indices) return
        Collections.swap(items, from, to)
        orderDirty = true
        notifyItemMoved(from, to)
    }

    fun commitOrder() {
        if (!orderDirty) return
        orderDirty = false
        Prefs.metricOrder = items.toList()
    }

    private fun metricDescriptionRes(metric: MetricType): Int = when (metric) {
        MetricType.FPS -> R.string.metric_desc_fps
        MetricType.CPU -> R.string.metric_desc_cpu
        MetricType.GPU -> R.string.metric_desc_gpu
        MetricType.TEMP -> R.string.metric_desc_temp
        MetricType.SOCD -> R.string.metric_desc_socd
        MetricType.RAM -> R.string.metric_desc_ram
        MetricType.PING -> R.string.metric_desc_ping
    }
}