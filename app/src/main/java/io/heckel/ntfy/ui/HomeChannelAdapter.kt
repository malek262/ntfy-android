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
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.util.decodeMessage
import io.heckel.ntfy.util.displayName

/**
 * Rows of the "Channels" section on the Home screen: accent dot, display name with a preview of
 * the newest message, its timestamp and the unread count pill.
 */
class HomeChannelAdapter(
    private val appBaseUrl: String?,
    private val onClick: (Subscription) -> Unit,
    private val onLongClick: (Subscription) -> Unit
) : ListAdapter<HomeChannelItem, HomeChannelAdapter.ChannelViewHolder>(DIFF) {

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
        private val preview: TextView = itemView.findViewById(R.id.home_channel_preview)
        private val time: TextView = itemView.findViewById(R.id.home_channel_time)
        private val count: TextView = itemView.findViewById(R.id.home_channel_count)
        private val divider: View = itemView.findViewById(R.id.home_channel_divider)

        init {
            dot.background = HomeShapes.dot()
            count.background = HomeShapes.countPillBackground(itemView.context)
        }

        fun bind(item: HomeChannelItem) {
            val context = itemView.context
            val subscription = item.subscription
            val latest = item.latest

            dot.backgroundTintList = ColorStateList.valueOf(Design.channelAccent(context, subscription.accentColor))
            name.text = displayName(appBaseUrl, subscription)

            if (latest == null) {
                preview.text = context.getString(R.string.home_channel_no_messages)
                preview.setTextColor(ContextCompat.getColor(context, R.color.exec_text_metadata))
                time.isVisible = false
            } else {
                preview.text = latest.title.ifEmpty { decodeMessage(latest) }
                preview.setTextColor(ContextCompat.getColor(context, R.color.exec_text_secondary))
                time.isVisible = true
                time.text = Design.formatTimestamp(context, latest.timestamp)
            }

            count.isVisible = subscription.newCount > 0
            count.text = if (subscription.newCount > MAX_COUNT) "$MAX_COUNT+" else subscription.newCount.toString()

            divider.isVisible = !item.isLast

            itemView.setOnClickListener { onClick(subscription) }
            itemView.setOnLongClickListener {
                onLongClick(subscription)
                true
            }
        }
    }

    companion object {
        private const val MAX_COUNT = 99

        private val DIFF = object : DiffUtil.ItemCallback<HomeChannelItem>() {
            override fun areItemsTheSame(oldItem: HomeChannelItem, newItem: HomeChannelItem) =
                oldItem.subscription.id == newItem.subscription.id

            override fun areContentsTheSame(oldItem: HomeChannelItem, newItem: HomeChannelItem) = oldItem == newItem
        }
    }
}
