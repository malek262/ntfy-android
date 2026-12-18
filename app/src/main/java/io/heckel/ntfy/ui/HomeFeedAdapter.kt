package io.heckel.ntfy.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.util.decodeMessage

/**
 * Cards of the "Active" section on the Home screen. One card per unacknowledged notification,
 * newest first (ordering is provided by the repository).
 */
class HomeFeedAdapter(
    private val repository: Repository,
    private val onOpen: (Notification) -> Unit,
    private val onAcknowledge: (Notification) -> Unit
) : ListAdapter<HomeFeedItem, HomeFeedAdapter.FeedViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FeedViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_home_feed, parent, false)
        return FeedViewHolder(view)
    }

    override fun onBindViewHolder(holder: FeedViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class FeedViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private var boundNotificationId: String? = null
        private val content: View = itemView.findViewById(R.id.home_feed_content)
        private val channel: TextView = itemView.findViewById(R.id.home_feed_channel)
        private val timestamp: TextView = itemView.findViewById(R.id.home_feed_timestamp)
        private val title: TextView = itemView.findViewById(R.id.home_feed_title)
        private val message: TextView = itemView.findViewById(R.id.home_feed_message)
        private val readFull: TextView = itemView.findViewById(R.id.home_feed_read_full)
        private val actions: View = itemView.findViewById(R.id.home_feed_actions)
        private val acknowledge: TextView = itemView.findViewById(R.id.home_feed_acknowledge)
        private val open: TextView = itemView.findViewById(R.id.home_feed_open)

        init {
            acknowledge.background = HomeShapes.acknowledgeBackground(itemView.context)
            itemView.foreground = HomeShapes.activeCardRipple(itemView.context)
        }

        fun bind(item: HomeFeedItem) {
            val context = itemView.context
            val notification = item.notification
            val compact = repository.getCardDensity() == Repository.CARD_DENSITY_COMPACT

            // Start padding = accent bar width + gap to the content column
            val padding = Design.dp(context, if (compact) 10 else 12)
            content.setPadding(
                Design.dp(context, HomeShapes.ACCENT_BAR_WIDTH_DP + HomeShapes.ACCENT_BAR_GAP_DP),
                padding,
                padding,
                padding
            )
            (itemView.layoutParams as? RecyclerView.LayoutParams)?.let { params ->
                params.bottomMargin = Design.dp(context, 8)
                itemView.layoutParams = params
            }

            itemView.background = HomeShapes.activeCardBackground(
                context,
                Design.priorityColor(context, notification.priority)
            )
            channel.text = item.channelName
            channel.isVisible = item.channelName.isNotEmpty()
            timestamp.text = Design.formatTimestamp(context, notification.timestamp)

            title.isVisible = notification.title.isNotEmpty()
            title.text = notification.title

            message.maxLines = if (compact) 2 else 4
            message.text = decodeMessage(notification)
            boundNotificationId = notification.id
            updateReadFullVisibility()
            // The layout only exists after the first measure pass; ignore the callback if the
            // holder was rebound to another notification in the meantime
            message.doOnPreDraw {
                if (boundNotificationId == notification.id) {
                    updateReadFullVisibility()
                }
            }

            actions.isVisible = repository.getCardQuickActions()

            itemView.setOnClickListener { onOpen(notification) }
            open.setOnClickListener { onOpen(notification) }
            acknowledge.setOnClickListener { onAcknowledge(notification) }
        }

        private fun updateReadFullVisibility() {
            val layout = message.layout
            // getEllipsisCount() indexes an array sized by the actual line count: only the last
            // laid-out line may be queried, anything else throws IndexOutOfBoundsException
            val lastLine = (layout?.lineCount ?: 0) - 1
            readFull.isVisible = layout != null && lastLine >= 0 && layout.getEllipsisCount(lastLine) > 0
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HomeFeedItem>() {
            override fun areItemsTheSame(oldItem: HomeFeedItem, newItem: HomeFeedItem) =
                oldItem.notification.id == newItem.notification.id

            override fun areContentsTheSame(oldItem: HomeFeedItem, newItem: HomeFeedItem) = oldItem == newItem
        }
    }
}
