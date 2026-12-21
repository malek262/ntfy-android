package io.heckel.ntfy.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.heckel.ntfy.R

/**
 * Shared binding of one tab view (`item_home_tab.xml`). The fixed "All"/"Important" tabs and the
 * scrolling channel tabs must look exactly the same, so both go through this function.
 */
object HomeTabBinder {

    fun bind(itemView: View, tab: HomeTab, onClick: (HomeTab) -> Unit) {
        val context = itemView.context
        val dot = itemView.findViewById<View>(R.id.home_tab_dot)
        val label = itemView.findViewById<TextView>(R.id.home_tab_label)
        val count = itemView.findViewById<TextView>(R.id.home_tab_count)
        val row = itemView.findViewById<View>(R.id.home_tab_row)

        label.text = tab.label
        label.setTextColor(
            if (tab.selected) Design.textPrimary(context) else Design.textSecondary(context)
        )

        // A fresh oval per bind, so a recycled view never keeps the tint of the previous tab
        dot.background = HomeShapes.dot()
        dot.isVisible = tab.important
        if (tab.important) {
            dot.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.exec_priority_urgent)
            )
        }

        count.isVisible = tab.count > 0
        count.text = tab.count.toString()
        count.setTextColor(
            if (tab.selected) Design.textPrimary(context) else Design.textMetadata(context)
        )

        // Drawn as a background: a match_parent indicator view would stretch the wrap_content tab
        row.setBackgroundResource(if (tab.selected) R.drawable.home_tab_selected_background else 0)

        itemView.setOnClickListener { onClick(tab) }
    }
}

/**
 * Channel tabs of the inbox. "All" and "Important" are pinned outside the list (see
 * `activity_main.xml`), so this adapter only carries the per-subscription tabs.
 */
class HomeTabAdapter(
    private val onClick: (HomeTab) -> Unit
) : ListAdapter<HomeTab, HomeTabAdapter.TabViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_home_tab, parent, false)
        return TabViewHolder(view)
    }

    override fun onBindViewHolder(holder: TabViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class TabViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        fun bind(tab: HomeTab) = HomeTabBinder.bind(itemView, tab, onClick)
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HomeTab>() {
            override fun areItemsTheSame(oldItem: HomeTab, newItem: HomeTab) = oldItem.filter == newItem.filter
            override fun areContentsTheSame(oldItem: HomeTab, newItem: HomeTab) = oldItem == newItem
        }
    }
}
