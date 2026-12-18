package io.heckel.ntfy.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.util.PRIORITY_DEFAULT
import io.heckel.ntfy.util.PRIORITY_HIGH
import io.heckel.ntfy.util.PRIORITY_MAX
import io.heckel.ntfy.util.decodeMessage

/**
 * Notification rows of a day group. Tap opens the reader, long-press opens the channel screen.
 */
class HomeRowAdapter(
    private val onOpen: (Notification) -> Unit,
    private val onLongPress: (Notification) -> Unit
) : ListAdapter<HomeFeedItem, HomeRowAdapter.RowViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_home_row, parent, false)
        return RowViewHolder(view)
    }

    override fun onBindViewHolder(holder: RowViewHolder, position: Int) {
        holder.bind(getItem(position), position == itemCount - 1)
    }

    inner class RowViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val content: View = itemView.findViewById(R.id.home_row_content)
        private val iconBackground: View = itemView.findViewById(R.id.home_row_icon_background)
        private val icon: ImageView = itemView.findViewById(R.id.home_row_icon)
        private val meta: TextView = itemView.findViewById(R.id.home_row_meta)
        private val unread: View = itemView.findViewById(R.id.home_row_unread)
        private val timestamp: TextView = itemView.findViewById(R.id.home_row_timestamp)
        private val title: TextView = itemView.findViewById(R.id.home_row_title)
        private val body: TextView = itemView.findViewById(R.id.home_row_body)
        private val divider: View = itemView.findViewById(R.id.home_row_divider)

        init {
            iconBackground.background = HomeShapes.dot()
            unread.background = HomeShapes.dot()
        }

        fun bind(item: HomeFeedItem, isLast: Boolean) {
            val context = itemView.context
            val notification = item.notification
            val priority = notification.priority

            when {
                priority >= PRIORITY_MAX -> {
                    iconBackground.backgroundTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.exec_priority_urgent_container)
                    )
                    icon.setImageResource(R.drawable.home_ic_notifications_active)
                    icon.imageTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.exec_priority_urgent_on)
                    )
                }
                priority == PRIORITY_HIGH -> {
                    iconBackground.backgroundTintList = ColorStateList.valueOf(Design.priorityHighContainer(context))
                    icon.setImageResource(R.drawable.home_ic_bolt)
                    icon.imageTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.exec_priority_high)
                    )
                }
                priority == PRIORITY_DEFAULT -> {
                    iconBackground.backgroundTintList = ColorStateList.valueOf(Design.accentContainer(context))
                    icon.setImageResource(R.drawable.home_ic_bell)
                    icon.imageTintList = ColorStateList.valueOf(Design.accentBright(context))
                }
                else -> {
                    iconBackground.backgroundTintList = ColorStateList.valueOf(Design.surfaceHigh(context))
                    icon.setImageResource(R.drawable.home_ic_box)
                    icon.imageTintList = ColorStateList.valueOf(Design.textSecondary(context))
                }
            }

            meta.text = context.getString(R.string.home_row_meta, item.channelName, priority)
            meta.setTextColor(
                if (priority == PRIORITY_HIGH) {
                    ContextCompat.getColor(context, R.color.exec_priority_high)
                } else {
                    Design.textSecondary(context)
                }
            )

            unread.isVisible = !notification.isRead
            if (!notification.isRead) {
                unread.backgroundTintList = ColorStateList.valueOf(Design.accentBright(context))
            }
            timestamp.text = Design.formatTimestamp(context, notification.timestamp)

            val hasTitle = notification.title.isNotEmpty()
            val decoded = decodeMessage(notification)
            if (hasTitle) {
                title.text = notification.title
                body.isVisible = true
                body.text = decoded
            } else {
                title.text = decoded
                body.isVisible = false
            }

            divider.isVisible = !isLast

            content.setOnClickListener { onOpen(notification) }
            content.setOnLongClickListener {
                onLongPress(notification)
                true
            }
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
