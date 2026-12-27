package io.heckel.ntfy.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.util.MessagePreview
import io.heckel.ntfy.util.PRIORITY_MAX
import io.heckel.ntfy.util.decodeMessage

internal fun bindChannelMark(view: TextView, name: String, accent: String?) {
    val context = view.context
    val color = Design.channelAccent(context, accent)
    val words = name.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    val initials = words.take(2).joinToString("") { it.substring(0, Character.offsetByCodePoints(it, 0, 1)) }.uppercase()
    view.text = initials.ifBlank { "#" }
    view.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_DIP)
    view.background = HomeShapes.rounded(context, 10, ChannelBadgeKit.tintOver(Design.surface(context), color, 0.22f))
    view.setTextColor(ChannelBadgeKit.tintOver(color, Design.textPrimary(context), 0.55f))
}

internal class HomeMessageViews(root: View) {
    private val icon = root.findViewById<TextView>(R.id.home_row_icon)
    private val name = root.findViewById<TextView>(R.id.home_row_meta)
    private val unread = root.findViewById<View>(R.id.home_row_unread)
    private val priority = root.findViewById<TextView>(R.id.home_row_priority)
    private val timestamp = root.findViewById<TextView>(R.id.home_row_timestamp)
    private val compactTime = root.findViewById<TextView>(R.id.home_row_compact_time)
    private val compactPriority = root.findViewById<TextView>(R.id.home_row_compact_priority)
    private val footer = root.findViewById<View>(R.id.home_row_footer)
    private val title = root.findViewById<TextView>(R.id.home_row_title)
    private val body = root.findViewById<TextView>(R.id.home_row_body)

    init {
        unread.background = HomeShapes.dot().apply { setColor(ContextCompat.getColor(root.context, R.color.exec_unread)) }
    }

    fun bind(item: HomeFeedItem, pinned: Boolean) {
        val context = name.context
        val n = item.notification
        bindChannelMark(icon, item.channelName, item.accent)
        name.text = item.channelName
        val state = when {
            n.isArchived && n.isAcknowledged -> R.string.channel_acknowledged
            n.isArchived -> R.string.channel_archived
            n.isRead -> R.string.home_read
            else -> R.string.home_unread
        }
        name.contentDescription = context.getString(R.string.home_channel_status, item.channelName, context.getString(state))
        unread.isVisible = !n.isRead && !n.isArchived
        unread.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        priority.text = context.getString(R.string.exec_priority_level_format, Design.priorityLabel(context, n.priority), n.priority)
        priority.setTextColor(if (n.isArchived) Design.textSecondary(context) else Design.priorityColor(context, n.priority))
        timestamp.text = if (pinned || n.isArchived) Design.formatTimestamp(context, n.timestamp) else Design.formatClock(context, n.timestamp)
        val compact = item.compact && !pinned && !n.isArchived && context.resources.configuration.fontScale <= 1.25f
        icon.isVisible = !compact
        footer.isVisible = !compact
        compactTime.isVisible = compact
        compactPriority.isVisible = compact
        if (compact) {
            compactTime.text = timestamp.text
            compactPriority.text = context.getString(R.string.settings_customization_priority_number, n.priority)
            compactPriority.contentDescription = priority.text
            compactPriority.setTextColor(priority.currentTextColor)
        }
        val message = MessagePreview.present(n.title, decodeMessage(n), item.channelName, item.topic, n.priority)
        title.typeface = ResourcesCompat.getFont(context, if (n.isRead) R.font.inter_medium else R.font.inter_semibold)
        title.textSize = if (pinned) 19f else 16f
        title.maxLines = if (compact) Int.MAX_VALUE else 2
        title.text = message.title?.let { MessagePreview.strip(it) }
        title.isVisible = !title.text.isNullOrBlank()
        body.text = message.displayPreview
        body.isVisible = body.text.isNotBlank()
        alignMessageDetails(title, body, message)
        body.maxLines = if (pinned) 3 else if (compact) 1 else 2
    }
}

class HomeRowAdapter(
    private val onOpen: (Notification) -> Unit,
    private val onLongPress: (Notification) -> Unit
) : ListAdapter<HomeFeedItem, HomeRowAdapter.RowViewHolder>(DIFF) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = RowViewHolder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_home_row, parent, false)
    )

    override fun onBindViewHolder(holder: RowViewHolder, position: Int) {
        holder.bind(getItem(position), position == itemCount - 1)
    }

    inner class RowViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val content = itemView.findViewById<View>(R.id.home_row_content)
        private val views = HomeMessageViews(content)
        private val divider = itemView.findViewById<View>(R.id.home_row_divider)

        fun bind(item: HomeFeedItem, isLast: Boolean) {
            // P5 messages after the pinned one still need the same urgent surface.
            val urgent = !item.notification.isArchived && item.notification.priority >= PRIORITY_MAX
            content.setBackgroundColor(ContextCompat.getColor(content.context,
                if (urgent) R.color.exec_urgent_surface else android.R.color.transparent))
            val vertical = Design.dp(content.context, if (item.compact) 6 else 12)
            content.updatePadding(top = vertical, bottom = vertical)
            views.bind(item, pinned = false)
            divider.isVisible = !isLast
            content.setOnClickListener { onOpen(item.notification) }
            content.setOnLongClickListener { onLongPress(item.notification); true }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HomeFeedItem>() {
            override fun areItemsTheSame(oldItem: HomeFeedItem, newItem: HomeFeedItem) =
                oldItem.notification.id == newItem.notification.id &&
                    oldItem.notification.subscriptionId == newItem.notification.subscriptionId

            override fun areContentsTheSame(oldItem: HomeFeedItem, newItem: HomeFeedItem) = oldItem == newItem
        }
    }
}
