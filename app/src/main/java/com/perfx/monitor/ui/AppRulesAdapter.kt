package com.perfx.monitor.ui

import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.perfx.monitor.data.Prefs
import com.perfx.monitor.databinding.ItemAppRuleBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val searchKey: String,
    val enabled: Boolean
)

class AppRulesAdapter(
    private val pm: PackageManager,
    private val scope: CoroutineScope,
    private val onToggle: (String, Boolean) -> Unit
) : ListAdapter<InstalledAppItem, AppRulesAdapter.VH>(DIFF_CALLBACK) {

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<InstalledAppItem>() {
            override fun areItemsTheSame(oldItem: InstalledAppItem, newItem: InstalledAppItem): Boolean =
                oldItem.packageName == newItem.packageName

            override fun areContentsTheSame(oldItem: InstalledAppItem, newItem: InstalledAppItem): Boolean =
                oldItem == newItem
        }
    }

    class VH(val binding: ItemAppRuleBinding) : RecyclerView.ViewHolder(binding.root) {
        var iconJob: Job? = null
    }

    private var allItems: List<InstalledAppItem> = emptyList()
    private val enabledState = HashMap<String, Boolean>()
    private var lastQuery = ""

    private val iconCache = LruCache<String, Drawable>(150)

    fun submitAll(list: List<InstalledAppItem>) {
        allItems = list
        enabledState.clear()
        list.forEach { enabledState[it.packageName] = it.enabled }
        applyFilter(lastQuery)
    }

    fun applyFilter(query: String) {
        lastQuery = query.trim().lowercase()
        val filtered = if (lastQuery.isEmpty()) {
            allItems
        } else {
            allItems.filter { it.searchKey.contains(lastQuery) }
        }
        submitList(filtered)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemAppRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onViewRecycled(holder: VH) {
        holder.iconJob?.cancel()
        holder.iconJob = null
        super.onViewRecycled(holder)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.iconJob?.cancel()
        holder.iconJob = null

        with(holder.binding) {
            tvAppName.text = item.label
            tvAppPkg.text = item.packageName

            val cached = iconCache.get(item.packageName)
            if (cached != null) {
                ivAppIcon.setImageDrawable(cached)
            } else {
                ivAppIcon.setImageResource(android.R.drawable.sym_def_app_icon)
                val targetPkg = item.packageName
                holder.iconJob = scope.launch(Dispatchers.IO) {
                    val loaded = runCatching { pm.getApplicationIcon(targetPkg) }.getOrNull()
                    if (loaded != null) {
                        iconCache.put(targetPkg, loaded)
                        withContext(Dispatchers.Main) {
                            if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION &&
                                getItem(holder.bindingAdapterPosition).packageName == targetPkg
                            ) {
                                ivAppIcon.setImageDrawable(loaded)
                            }
                        }
                    }
                }
            }

            switchApp.setOnCheckedChangeListener(null)
            switchApp.isChecked = enabledState[item.packageName] == true
            switchApp.setOnCheckedChangeListener { _, isChecked ->
                enabledState[item.packageName] = isChecked
                Prefs.setAppEnabled(item.packageName, isChecked)
                onToggle(item.packageName, isChecked)
            }
        }
    }
}