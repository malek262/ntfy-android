package io.heckel.ntfy.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification

/**
 * Day groups of the inbox. Each group is one container with a header row and its own row list;
 * the inner list never scrolls on its own because the page is a single NestedScrollView.
 */
class HomeFeedAdapter(
    private val onOpen: (Notification) -> Unit,
    private val onLongPress: (Notification) -> Unit
) : ListAdapter<HomeGroup, HomeFeedAdapter.GroupViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GroupViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_home_group, parent, false)
        return GroupViewHolder(view)
    }

    override fun onBindViewHolder(holder: GroupViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class GroupViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val day: TextView = itemView.findViewById(R.id.home_group_day)
        private val count: TextView = itemView.findViewById(R.id.home_group_count)
        private val list: RecyclerView = itemView.findViewById(R.id.home_group_list)
        private val rowAdapter = HomeRowAdapter(onOpen, onLongPress)

        init {
            itemView.background = HomeShapes.groupBackground(itemView.context)
            list.layoutManager = LinearLayoutManager(itemView.context)
            list.isNestedScrollingEnabled = false
            list.adapter = rowAdapter
        }

        fun bind(group: HomeGroup) {
            val context = itemView.context
            day.text = group.dayLabel
            count.text = context.resources.getQuantityString(
                if (group.followsPinned) R.plurals.home_group_other_count else R.plurals.home_group_count,
                group.items.size,
                group.items.size
            )
            rowAdapter.submitList(group.items)
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HomeGroup>() {
            override fun areItemsTheSame(oldItem: HomeGroup, newItem: HomeGroup) =
                oldItem.dayLabel == newItem.dayLabel

            override fun areContentsTheSame(oldItem: HomeGroup, newItem: HomeGroup) = oldItem == newItem
        }
    }
}
