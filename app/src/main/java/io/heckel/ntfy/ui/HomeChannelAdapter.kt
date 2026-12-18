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
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.util.displayName

/**
 * Quick-access channel buttons on the Home screen. One tactile button per subscription, nothing
 * but a color dot, the display name and an unread count pill.
 */
class HomeChannelAdapter(
    private val appBaseUrl: String?,
    private val onClick: (Subscription) -> Unit,
    private val onLongClick: (Subscription) -> Unit
) : ListAdapter<Subscription, HomeChannelAdapter.ChannelViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_home_channel, parent, false)
        return ChannelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ChannelViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val dot: View = itemView.findViewById(R.id.home_channel_dot)
        private val name: TextView = itemView.findViewById(R.id.home_channel_name)
        private val count: TextView = itemView.findViewById(R.id.home_channel_count)

        init {
            itemView.background = HomeShapes.channelBackground(itemView.context)
            dot.background = HomeShapes.dot()
            count.background = HomeShapes.pillBackground(itemView.context)
        }

        fun bind(subscription: Subscription) {
            val context = itemView.context
            dot.backgroundTintList = ColorStateList.valueOf(Design.channelAccent(context, subscription.accentColor))
            name.text = displayName(appBaseUrl, subscription)
            count.isVisible = subscription.newCount > 0
            count.text = if (subscription.newCount > MAX_COUNT) "$MAX_COUNT+" else subscription.newCount.toString()
            itemView.setOnClickListener { onClick(subscription) }
            itemView.setOnLongClickListener {
                onLongClick(subscription)
                true
            }
        }
    }

    companion object {
        private const val MAX_COUNT = 99

        private val DIFF = object : DiffUtil.ItemCallback<Subscription>() {
            override fun areItemsTheSame(oldItem: Subscription, newItem: Subscription) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: Subscription, newItem: Subscription) = oldItem == newItem
        }
    }
}
