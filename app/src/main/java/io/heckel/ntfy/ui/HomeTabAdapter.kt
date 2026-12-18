package io.heckel.ntfy.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.heckel.ntfy.R

/**
 * Channel tabs above the inbox list: "All", "Important" and one tab per subscription. The selected
 * tab carries the accent bar at its bottom edge.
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
        private val dot: View = itemView.findViewById(R.id.home_tab_dot)
        private val label: TextView = itemView.findViewById(R.id.home_tab_label)
        private val count: TextView = itemView.findViewById(R.id.home_tab_count)
        private val bar: View = itemView.findViewById(R.id.home_tab_bar)

        init {
            dot.background = HomeShapes.dot()
        }

        fun bind(tab: HomeTab) {
            val context = itemView.context
            label.text = tab.label
            label.setTextColor(
                if (tab.selected) Design.textPrimary(context) else Design.textSecondary(context)
            )

            dot.isVisible = tab.important
            if (tab.important) {
                dot.backgroundTintList = ColorStateList.valueOf(
                    androidx.core.content.ContextCompat.getColor(context, R.color.exec_priority_urgent)
                )
            }

            count.isVisible = tab.count > 0
            count.text = tab.count.toString()
            count.setTextColor(
                if (tab.selected) Design.textPrimary(context) else Design.textMetadata(context)
            )

            bar.isVisible = tab.selected

            itemView.setOnClickListener { onClick(tab) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HomeTab>() {
            override fun areItemsTheSame(oldItem: HomeTab, newItem: HomeTab) = oldItem.filter == newItem.filter
            override fun areContentsTheSame(oldItem: HomeTab, newItem: HomeTab) = oldItem == newItem
        }
    }
}
