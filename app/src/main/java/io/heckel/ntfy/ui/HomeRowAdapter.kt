package io.heckel.ntfy.ui

import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.util.MessagePreview
import io.heckel.ntfy.util.decodeMessage

/**
 * Notification rows of a day group. Tap opens the reader, long-press opens the channel screen.
 *
 * Priority is the primary axis (leading rail + badge in the meta row); read state is weight plus
 * the dot on the avatar, never colour.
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
        private val priorityBadge: TextView = itemView.findViewById(R.id.home_row_priority)
        private val meta: TextView = itemView.findViewById(R.id.home_row_meta)
        private val unread: View = itemView.findViewById(R.id.home_row_unread)
        private val rail: View = itemView.findViewById(R.id.home_row_rail)
        private val timestamp: TextView = itemView.findViewById(R.id.home_row_timestamp)
        private val title: TextView = itemView.findViewById(R.id.home_row_title)
        private val body: TextView = itemView.findViewById(R.id.home_row_body)
        private val divider: View = itemView.findViewById(R.id.home_row_divider)

        init {
            iconBackground.background = HomeShapes.dot()
            unread.background = HomeShapes.dot()
            val lineHeight = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                PREVIEW_LINE_HEIGHT_SP,
                itemView.context.resources.displayMetrics
            ).toInt()
            TextViewCompat.setLineHeight(body, lineHeight)
        }

        fun bind(item: HomeFeedItem, isLast: Boolean) {
            val context = itemView.context
            val notification = item.notification
            val priority = notification.priority
            val roleColor = Design.priorityColor(context, priority)

            // The avatar is deliberately neutral: the rail and the badge carry the priority
            iconBackground.backgroundTintList = ColorStateList.valueOf(Design.surfaceHighest(context))
            icon.setImageResource(R.drawable.home_ic_bell)
            icon.imageTintList = ColorStateList.valueOf(Design.textSecondary(context))

            rail.backgroundTintList = ColorStateList.valueOf(roleColor)

            // One badge component everywhere (rows, pinned card, channel cards)
            ChannelBadgeKit.bindPriorityBadge(priorityBadge, priority)

            // One casing rule for the channel name everywhere: lowercase, ellipsised
            meta.text = HomeShapes.noBreakSlashes(item.channelName.lowercase())
            meta.setTextColor(Design.textSecondary(context))

            // Unread = dot on the avatar + semibold title
            val isUnread = !notification.isRead
            unread.isVisible = isUnread
            if (isUnread) {
                unread.backgroundTintList = ColorStateList.valueOf(Design.accentBright(context))
            }
            title.typeface = ResourcesCompat.getFont(
                context,
                if (isUnread) R.font.space_grotesk_semibold else R.font.space_grotesk_medium
            )
            timestamp.text = Design.formatTimestamp(context, notification.timestamp)

            // Previews must never leak markdown markers
            val decoded = decodeMessage(notification)
            val rowTitle = MessagePreview.titleFor(notification.title, decoded, item.channelName)
            title.isVisible = rowTitle != null
            title.text = rowTitle?.let { HomeShapes.noBreakSlashes(it) }.orEmpty()
            val preview = MessagePreview.bodyFor(notification.title, decoded, item.channelName)
            body.isVisible = preview.isNotEmpty()
            body.text = HomeShapes.noBreakSlashes(preview)

            applyDirection(rowTitle, preview)

            divider.isVisible = !isLast

            content.setOnClickListener { onOpen(notification) }
            content.setOnLongClickListener {
                onLongPress(notification)
                true
            }
        }

        /**
         * Row direction follows the first strong character of the title and the preview, so a
         * right-to-left message keeps every line on the same start edge.
         */
        private fun applyDirection(rowTitle: String?, preview: String) {
            val rtl = isRtl(rowTitle) || isRtl(preview)
            content.layoutDirection =
                if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            val direction = if (rtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            meta.textDirection = direction
            title.textDirection = direction
            body.textDirection = direction
            timestamp.textDirection = direction
        }

        private fun isRtl(text: String?): Boolean {
            if (text.isNullOrEmpty()) {
                return false
            }
            for (character in text) {
                when (Character.getDirectionality(character)) {
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING,
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE,
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT_ISOLATE -> return true
                    Character.DIRECTIONALITY_LEFT_TO_RIGHT,
                    Character.DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING,
                    Character.DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE,
                    Character.DIRECTIONALITY_LEFT_TO_RIGHT_ISOLATE -> return false
                    else -> Unit // Neutral characters do not decide the direction
                }
            }
            return false
        }
    }

    companion object {
        private const val PREVIEW_LINE_HEIGHT_SP = 20f

        private val DIFF = object : DiffUtil.ItemCallback<HomeFeedItem>() {
            override fun areItemsTheSame(oldItem: HomeFeedItem, newItem: HomeFeedItem) =
                oldItem.notification.id == newItem.notification.id

            override fun areContentsTheSame(oldItem: HomeFeedItem, newItem: HomeFeedItem) = oldItem == newItem
        }
    }
}
