package io.heckel.ntfy.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButton
import com.stfalcon.imageviewer.StfalconImageViewer
import io.heckel.ntfy.R
import io.heckel.ntfy.db.*
import io.heckel.ntfy.msg.DownloadAttachmentWorker
import io.heckel.ntfy.msg.DownloadManager
import io.heckel.ntfy.msg.DownloadType
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.msg.NotificationService.Companion.ACTION_COPY
import io.heckel.ntfy.msg.NotificationService.Companion.ACTION_VIEW
import io.heckel.ntfy.util.Log
import io.heckel.ntfy.util.MessagePreview
import io.heckel.ntfy.util.PRIORITY_MAX
import io.heckel.ntfy.util.canOpenAttachment
import io.heckel.ntfy.util.copyToClipboard
import io.heckel.ntfy.util.decodeMessage
import io.heckel.ntfy.util.ensureSafeNewFile
import io.heckel.ntfy.util.FileInfo
import io.heckel.ntfy.util.fileName
import io.heckel.ntfy.util.formatActionLabel
import io.heckel.ntfy.util.formatBytes
import io.heckel.ntfy.util.formatDateShort
import io.heckel.ntfy.util.maybeFileStat
import io.heckel.ntfy.util.mimeTypeToIconResource
import io.heckel.ntfy.util.readBitmapFromUriOrNull
import io.heckel.ntfy.util.splitTags
import io.heckel.ntfy.util.supportedImage
import io.heckel.ntfy.util.toEmoji
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

/**
 * One row of the channel list: either a date separator or a notification card.
 */
sealed class DetailItem {
    data class DateSeparator(val label: String) : DetailItem()
    data class Card(val notification: Notification) : DetailItem()
    data class Footer(val label: String) : DetailItem()
    data class LoadMore(val label: String) : DetailItem()
}

/**
 * The two shared chips of the channel screen and the reader: one priority badge (28dp, 8dp radius,
 * 12% tint of the priority role plus a 1dp outline in the role colour) and one tag chip. Every
 * surface must build them through here so a message looks identical wherever it appears.
 */
internal object ChannelBadgeKit {
    const val BADGE_HEIGHT_DP = 28
    const val BADGE_RADIUS_DP = 8
    private const val TINT_RATIO = 0.12f

    /** 12% of [overlay] blended over [base]. */
    fun tintOver(base: Int, overlay: Int, ratio: Float = TINT_RATIO): Int = Color.rgb(
        (Color.red(base) * (1f - ratio) + Color.red(overlay) * ratio).toInt(),
        (Color.green(base) * (1f - ratio) + Color.green(overlay) * ratio).toInt(),
        (Color.blue(base) * (1f - ratio) + Color.blue(overlay) * ratio).toInt()
    )

    /** Applies the canonical priority badge to [view]; the label is "Urgent P5", "Default P3", … */
    fun bindPriorityBadge(view: TextView, priority: Int) {
        val context = view.context
        val role = Design.priorityColor(context, priority)
        view.text = context.getString(
            R.string.exec_priority_level_format,
            Design.priorityLabel(context, priority),
            priority
        )
        view.setTextColor(role)
        view.textSize = 12f
        view.gravity = Gravity.CENTER_VERTICAL
        view.setPadding(0, 0, 0, 0)
        view.background = null
    }

    fun tagChip(context: Context, tag: String, marginEndDp: Int): TextView {
        val pill = TextView(context)
        val emoji = toEmoji(tag.removeSurrounding(":"))
        pill.text = emoji ?: tag
        pill.textSize = if (emoji == null) 13f else 16f
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.setTextColor(Design.textSecondary(context))
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.marginEnd = Design.dp(context, marginEndDp)
        pill.layoutParams = params
        return pill
    }
}

/**
 * Channel list: date separators + restyled notification cards (Active and History tab).
 */
class DetailAdapter(
    private val activity: Activity,
    private val lifecycleScope: CoroutineScope,
    private val repository: Repository,
    private val onClick: (Notification) -> Unit,
    private val onLongClick: (Notification) -> Unit,
    private val onLoadOlder: () -> Unit = {}
) : ListAdapter<DetailItem, RecyclerView.ViewHolder>(DetailItemDiffCallback) {

    val selected = mutableSetOf<String>() // Notification IDs

    // Quick actions are only rendered on the Active tab. The flag is read when a row is bound;
    // switching tabs always submits a different list, so the diff rebinds the rows. Do not notify
    // here: a manual notify would race with the diff that submitList() is about to dispatch.
    var activeTab: Boolean = true

    // Channel display name, used by MessagePreview to drop channel echoes from the previews
    var channelName: String = ""
    var channelTopic: String = ""

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is DetailItem.DateSeparator -> VIEW_TYPE_SEPARATOR
        is DetailItem.Card -> VIEW_TYPE_CARD
        is DetailItem.Footer -> VIEW_TYPE_FOOTER
        is DetailItem.LoadMore -> VIEW_TYPE_LOAD_MORE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_SEPARATOR -> SeparatorViewHolder(
                inflater.inflate(R.layout.item_channel_date_separator, parent, false)
            )
            VIEW_TYPE_FOOTER -> FooterViewHolder(TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                gravity = Gravity.CENTER
                val vertical = Design.dp(context, 20)
                setPadding(0, vertical, 0, vertical)
                textSize = 13f
                setTextColor(Design.textMetadata(context))
                maxLines = 1
            })
            VIEW_TYPE_LOAD_MORE -> LoadMoreViewHolder(TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Design.dp(context, 48)
                )
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.channel_bg_button)
                val horizontal = Design.dp(context, 16)
                setPadding(horizontal, 0, horizontal, 0)
                textSize = 13f
                setTextColor(Design.textPrimary(context))
                isAllCaps = false
                maxLines = 1
                isClickable = true
                isFocusable = true
            }, onLoadOlder)
            else -> CardViewHolder(
                activity,
                lifecycleScope,
                repository,
                inflater.inflate(R.layout.item_channel_notification, parent, false),
                selected,
                { notification -> onClick(notification) },
                { notification -> onLongClick(notification) }
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is DetailItem.DateSeparator -> (holder as SeparatorViewHolder).bind(item)
            is DetailItem.Footer -> (holder as FooterViewHolder).bind(item)
            is DetailItem.LoadMore -> (holder as LoadMoreViewHolder).bind(item)
            is DetailItem.Card -> (holder as CardViewHolder).bind(item.notification, activeTab, channelName, channelTopic)
        }
    }

    fun get(position: Int): DetailItem = getItem(position)

    /** Notification at [position], or null if the row is a date separator. */
    fun notificationAt(position: Int): Notification? = (getItem(position) as? DetailItem.Card)?.notification

    fun toggleSelection(notificationId: String) {
        if (selected.contains(notificationId)) {
            selected.remove(notificationId)
        } else {
            selected.add(notificationId)
        }
        val position = currentList.indexOfFirst { it is DetailItem.Card && it.notification.id == notificationId }
        if (position >= 0) {
            notifyItemChanged(position)
        }
    }

    class SeparatorViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val labelView: TextView = itemView.findViewById(R.id.channel_date_separator_text)

        fun bind(item: DetailItem.DateSeparator) {
            labelView.text = item.label
        }
    }

    /* Centred end-of-list line under the last card (Active tab). */
    class FooterViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        fun bind(item: DetailItem.Footer) {
            (itemView as TextView).text = item.label
        }
    }

    /* 48dp "Load older" footer shown when the History list is truncated. */
    class LoadMoreViewHolder(itemView: View, private val onLoadOlder: () -> Unit) :
        RecyclerView.ViewHolder(itemView) {
        fun bind(item: DetailItem.LoadMore) {
            val view = itemView as TextView
            view.text = item.label
            view.setOnClickListener { onLoadOlder() }
        }
    }

    /* ViewHolder for a notification card. */
    class CardViewHolder(
        private val activity: Activity,
        private val lifecycleScope: CoroutineScope,
        private val repository: Repository,
        itemView: View,
        private val selected: Set<String>,
        val onClick: (Notification) -> Unit,
        val onLongClick: (Notification) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        private var notification: Notification? = null
        private val rootView: View = itemView.findViewById(R.id.channel_card_root)
        private val accentView: View = itemView.findViewById(R.id.channel_card_accent)
        private val contentView: View = itemView.findViewById(R.id.channel_card_content)
        private val titleView: TextView = itemView.findViewById(R.id.channel_card_title)
        private val timestampView: TextView = itemView.findViewById(R.id.channel_card_timestamp)
        private val messageView: TextView = itemView.findViewById(R.id.channel_card_message)
        private val readFullView: TextView = itemView.findViewById(R.id.channel_card_read_full)
        private val pillsView: View = itemView.findViewById(R.id.channel_card_pills)
        private val priorityView: TextView = itemView.findViewById(R.id.channel_card_priority)
        private val tagsView: LinearLayout = itemView.findViewById(R.id.channel_card_tags)
        private val attachmentImageView: ImageView = itemView.findViewById(R.id.channel_card_attachment_image)
        private val attachmentBoxView: View = itemView.findViewById(R.id.channel_card_attachment_box)
        private val attachmentIconView: ImageView = itemView.findViewById(R.id.channel_card_attachment_icon)
        private val attachmentInfoView: TextView = itemView.findViewById(R.id.channel_card_attachment_info)
        private val serverActionsView: LinearLayout = itemView.findViewById(R.id.channel_card_server_actions)
        private val quickActionsView: View = itemView.findViewById(R.id.channel_card_quick_actions)
        private val acknowledgeView: TextView = itemView.findViewById(R.id.channel_card_acknowledge)
        private val snoozeView: TextView = itemView.findViewById(R.id.channel_card_snooze)

        private val historyStatus = itemView.findViewById<TextView>(R.id.channel_history_status)

        init {
            val config = itemView.resources.configuration
            if (config.fontScale > 1.25f || config.screenWidthDp < 350) {
                (quickActionsView as LinearLayout).orientation = LinearLayout.VERTICAL
                listOf(acknowledgeView, snoozeView).forEachIndexed { index, action ->
                    action.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = Design.dp(itemView.context, 6 * index) }
                }
            }
        }

        fun bind(notification: Notification, activeTab: Boolean, channelName: String, channelTopic: String) {
            this.notification = notification

            val context = itemView.context
            val compact = repository.getCardDensity() == Repository.CARD_DENSITY_COMPACT
            val urgent = activeTab && notification.priority >= PRIORITY_MAX

            // Card chrome: 12dp radius; urgent rows get the surface-high + urgent tint treatment
            rootView.background = cardBackground(context, selected.contains(notification.id), urgent)
            val padding = Design.dp(context, if (compact) 10 else 12)
            contentView.setPadding(padding, padding, padding, padding)
            (itemView.layoutParams as? RecyclerView.LayoutParams)?.let { params ->
                params.bottomMargin = Design.dp(context, if (compact) 6 else 8)
                itemView.layoutParams = params
            }

            // 4dp leading rail in the priority role on every card
            accentView.layoutParams = accentView.layoutParams.apply {
                width = Design.dp(context, 4)
            }
            accentView.background = bar(if (activeTab) Design.priorityColor(context, notification.priority) else Design.border(context))
            historyStatus.isVisible = !activeTab
            historyStatus.setText(if (notification.isAcknowledged) R.string.channel_acknowledged else R.string.channel_archived)

            // Previews never leak markdown markers and follow the same template on every card
            val decoded = decodeMessage(notification)
            val content = MessagePreview.present(notification.title, decoded, channelName, channelTopic, notification.priority)
            val rowTitle = content.title?.let { MessagePreview.strip(it) }
            titleView.isVisible = rowTitle != null
            titleView.text = rowTitle.orEmpty()

            timestampView.text = Design.formatClock(context, notification.timestamp)

            // Every card carries the canonical priority badge, including low priorities
            // ("Default P3", "Low P2"): priority is the primary axis of the list.
            ChannelBadgeKit.bindPriorityBadge(priorityView, notification.priority)

            messageView.maxLines = if (compact) 2 else 3
            messageView.text = content.displayPreview
            alignMessageDetails(titleView, messageView, content)
            messageView.isVisible = messageView.text.isNotBlank()
            if (!activeTab) {
                priorityView.background = null
                priorityView.setTextColor(Design.textSecondary(context))
            }
            updateReadFullVisibility()
            // The layout only exists after the first measure pass; ignore the callback if the
            // holder was rebound to another notification in the meantime
            rootView.doOnPreDraw {
                if (this@CardViewHolder.notification?.id == notification.id) {
                    updateReadFullVisibility()
                }
            }

            renderPills(context, notification)

            // Attachment + server actions (behavior unchanged, only restyled)
            val attachment = notification.attachment
            val attachmentFileStat = maybeFileStat(context, attachment?.contentUri)
            maybeRenderAttachment(context, notification, attachmentFileStat)
            maybeRenderActions(context, notification)
            attachmentBoxView.background = nestedBoxBackground(context)
            attachmentIconView.setColorFilter(Design.textSecondary(context))

            // Quick actions: Active tab only, and only if enabled in the settings
            val showQuickActions = activeTab && repository.getCardQuickActions()
            quickActionsView.isVisible = showQuickActions
            acknowledgeView.background = if (urgent) acknowledgePillBackground(context)
                else HomeShapes.rounded(context, 12, Design.accentContainer(context))
            acknowledgeView.setTextColor(if (urgent) ContextCompat.getColor(context, R.color.exec_on_accent_strong)
                else Design.accentBright(context))
            snoozeView.background = HomeShapes.rounded(context, 12, Design.surfaceHigh(context))
            snoozeView.foreground = HomeShapes.ripple(context, 12)
            acknowledgeView.foreground = HomeShapes.ripple(context, 12)
            readFullView.setOnClickListener { onClick(notification) }
            if (showQuickActions) {
                acknowledgeView.setOnClickListener {
                    lifecycleScope.launch(Dispatchers.Main) {
                        kotlinx.coroutines.withContext(Dispatchers.IO) {
                            InboxActions.acknowledge(context, repository, notification)
                        }
                        if (activity.isFinishing || activity.isDestroyed) return@launch
                        val bar = Snackbar.make(activity.findViewById<View>(android.R.id.content),
                            R.string.exec_acknowledged_toast, Snackbar.LENGTH_LONG)
                        activity.findViewById<View>(R.id.detail_composer_container)?.takeIf { it.isVisible }?.let {
                            bar.setAnchorView(it)
                        }
                        bar.setAction(R.string.home_undo) {
                            lifecycleScope.launch(Dispatchers.IO) { repository.restoreNotificationToActive(notification.id) }
                        }.setBackgroundTint(Design.surfaceHighest(context))
                            .setTextColor(Design.textPrimary(context))
                            .setActionTextColor(Design.accentBright(context))
                            .show()
                    }
                }
                snoozeView.setOnClickListener {
                    lifecycleScope.launch(Dispatchers.IO) {
                        InboxActions.snooze(context, repository, notification, SNOOZE_MINUTES)
                    }
                    Toast
                        .makeText(context, context.getString(R.string.exec_snoozed_toast, SNOOZE_MINUTES), Toast.LENGTH_SHORT)
                        .show()
                }
            }

            rootView.setOnClickListener { onClick(notification) }
            rootView.setOnLongClickListener { onLongClick(notification); true }
        }

        private fun updateReadFullVisibility() {
            readFullView.isVisible = listOf(titleView, messageView).any { view ->
                val layout = view.layout
                view.isVisible && layout != null && layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0
            }
        }

        private fun renderPills(context: Context, notification: Notification) {
            tagsView.removeAllViews()
            // Tags shorter than two characters read as a close button and are dropped
            val tags = MessagePreview.visibleTags(splitTags(notification.tags)).take(MAX_TAG_PILLS)

            tags.forEach { tag ->
                tagsView.addView(ChannelBadgeKit.tagChip(context, tag, marginEndDp = 4))
            }

            pillsView.visibility = if (tags.isNotEmpty()) View.VISIBLE else View.GONE
        }

        // 12dp radius; urgent rows use surface-high plus the 12% red tint overlay
        private fun cardBackground(context: Context, isSelected: Boolean, urgent: Boolean): Drawable {
            val base = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = Design.dp(context, 12).toFloat()
                setColor(if (urgent) Design.surfaceHigh(context) else Design.surface(context))
                setStroke(
                    if (isSelected) selectedStrokeWidth(context) else Design.dp(context, 1),
                    if (isSelected) Design.accentBright(context) else Design.border(context)
                )
            }
            if (!urgent) {
                return base
            }
            val overlay = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = Design.dp(context, 12).toFloat()
                setColor(ContextCompat.getColor(context, R.color.exec_urgent_tint))
            }
            return LayerDrawable(arrayOf(base, overlay))
        }

        private fun nestedBoxBackground(context: Context): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = Design.dp(context, 12).toFloat()
                setColor(Design.surfaceNested(context))
                setStroke(Design.dp(context, 1), Design.border(context))
            }

        // Primary action: filled accent, 12dp radius, text in exec_on_accent_strong
        private fun acknowledgePillBackground(context: Context): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = Design.dp(context, 12).toFloat()
                setColor(Design.accent(context))
            }

        // 1.5dp stroke for the selected (action mode) state
        private fun selectedStrokeWidth(context: Context): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            1.5f,
            context.resources.displayMetrics
        ).toInt()

        private fun bar(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
        }

        private fun maybeRenderAttachment(context: Context, notification: Notification, attachmentFileStat: FileInfo?) {
            val attachment = notification.attachment
            if (attachment == null) {
                attachmentImageView.visibility = View.GONE
                attachmentBoxView.visibility = View.GONE
                return
            }
            val image = attachment.contentUri != null && supportedImage(attachment.type) && previewableImage(attachmentFileStat)
            val bitmap = if (image) attachment.contentUri.readBitmapFromUriOrNull(context) else null
            maybeRenderAttachmentImage(context, bitmap, attachment)
            maybeRenderAttachmentBox(context, notification, attachment, attachmentFileStat, bitmap)
        }

        private fun maybeRenderAttachmentImage(context: Context, bitmap: Bitmap?, attachment: Attachment) {
            if (bitmap == null) {
                attachmentImageView.visibility = View.GONE
                return
            }
            try {
                Glide.with(context).load(attachment.contentUri).fitCenter().into(attachmentImageView)
                attachmentImageView.setOnClickListener {
                    StfalconImageViewer.Builder<Any?>(context, listOf(bitmap)) { imageView, _ ->
                        Glide.with(context).load(attachment.contentUri).into(imageView)
                    }
                        .allowZooming(true)
                        .withTransitionFrom(attachmentImageView)
                        .withHiddenStatusBar(false)
                        .show()
                }
                attachmentImageView.visibility = View.VISIBLE
            } catch (_: Exception) {
                attachmentImageView.visibility = View.GONE
            }
        }

        private fun maybeRenderAttachmentBox(context: Context, notification: Notification, attachment: Attachment, attachmentFileStat: FileInfo?, bitmap: Bitmap?) {
            if (bitmap != null) {
                attachmentBoxView.visibility = View.GONE
                return
            }
            attachmentInfoView.text = formatAttachmentDetails(context, attachment, attachmentFileStat)
            attachmentIconView.setImageResource(mimeTypeToIconResource(attachment.type))
            val attachmentBoxPopupMenu = maybeCreateMenuPopup(context, attachmentBoxView, notification, attachmentFileStat) // Heavy lifting not during on-click
            if (attachmentBoxPopupMenu != null) {
                attachmentBoxView.setOnClickListener { attachmentBoxPopupMenu.show() }
            } else {
                attachmentBoxView.setOnClickListener {
                    Toast
                        .makeText(context, context.getString(R.string.detail_item_cannot_download), Toast.LENGTH_LONG)
                        .show()
                }
            }
            attachmentBoxView.visibility = View.VISIBLE
        }

        private fun maybeCreateMenuPopup(context: Context, anchor: View?, notification: Notification, attachmentFileStat: FileInfo?): PopupMenu? {
            val popup = PopupMenu(context, anchor)
            popup.menuInflater.inflate(R.menu.menu_detail_attachment, popup.menu)
            val attachment = notification.attachment // May be null
            val hasAttachment = attachment != null
            val attachmentExists = attachmentFileStat != null
            val hasClickLink = notification.click != ""
            val downloadItem = popup.menu.findItem(R.id.detail_item_menu_download)
            val cancelItem = popup.menu.findItem(R.id.detail_item_menu_cancel)
            val openItem = popup.menu.findItem(R.id.detail_item_menu_open)
            val deleteItem = popup.menu.findItem(R.id.detail_item_menu_delete)
            val saveFileItem = popup.menu.findItem(R.id.detail_item_menu_save_file)
            val copyUrlItem = popup.menu.findItem(R.id.detail_item_menu_copy_url)
            val copyContentsItem = popup.menu.findItem(R.id.detail_item_menu_copy_contents)
            val expired = attachment?.expires != null && attachment.expires < System.currentTimeMillis()/1000
            val inProgress = attachment?.progress in 0..99
            if (attachment != null) {
                openItem.setOnMenuItemClickListener { openFile(context, attachment) }
                saveFileItem.setOnMenuItemClickListener { saveFile(context, attachment) }
                deleteItem.setOnMenuItemClickListener { deleteFile(context, notification, attachment) }
                copyUrlItem.setOnMenuItemClickListener { copyToClipboard(context, "attachment url", attachment.url); true }
                downloadItem.setOnMenuItemClickListener { downloadFile(context, notification) }
                cancelItem.setOnMenuItemClickListener { cancelDownload(context, notification) }
            }
            if (hasClickLink) {
                copyContentsItem.setOnMenuItemClickListener {
                    copyToClipboard(context, "notification", decodeMessage(notification)); true
                }
            }
            openItem.isVisible = hasAttachment && attachmentExists
            downloadItem.isVisible = hasAttachment && !attachmentExists && !expired && !inProgress
            deleteItem.isVisible = hasAttachment && attachmentExists
            saveFileItem.isVisible = hasAttachment && attachmentExists
            copyUrlItem.isVisible = hasAttachment && !expired
            cancelItem.isVisible = hasAttachment && inProgress
            copyContentsItem.isVisible = notification.click != ""
            val noOptions = !openItem.isVisible && !saveFileItem.isVisible && !downloadItem.isVisible
                    && !copyUrlItem.isVisible && !cancelItem.isVisible && !deleteItem.isVisible
                    && !copyContentsItem.isVisible
            if (noOptions) {
                return null
            }
            return popup
        }

        private fun formatAttachmentDetails(context: Context, attachment: Attachment, attachmentFileStat: FileInfo?): String {
            val name = attachment.name
            val exists = attachmentFileStat != null
            val notYetDownloaded = !exists && attachment.progress == ATTACHMENT_PROGRESS_NONE
            val downloading = !exists && attachment.progress in 0..99
            val deleted = !exists && (attachment.progress == ATTACHMENT_PROGRESS_DONE || attachment.progress == ATTACHMENT_PROGRESS_DELETED)
            val failed = !exists && attachment.progress == ATTACHMENT_PROGRESS_FAILED
            val expired = attachment.expires != null && attachment.expires < System.currentTimeMillis()/1000
            val expires = attachment.expires != null && attachment.expires > System.currentTimeMillis()/1000
            val infos = mutableListOf<String>()
            if (attachment.size != null) {
                infos.add(formatBytes(attachment.size))
            }
            if (notYetDownloaded) {
                if (expired) {
                    infos.add(context.getString(R.string.detail_item_download_info_not_downloaded_expired))
                } else if (expires) {
                    infos.add(context.getString(R.string.detail_item_download_info_not_downloaded_expires_x, formatDateShort(attachment.expires)))
                } else {
                    infos.add(context.getString(R.string.detail_item_download_info_not_downloaded))
                }
            } else if (downloading) {
                infos.add(context.getString(R.string.detail_item_download_info_downloading_x_percent, attachment.progress))
            } else if (deleted) {
                if (expired) {
                    infos.add(context.getString(R.string.detail_item_download_info_deleted_expired))
                } else if (expires) {
                    infos.add(context.getString(R.string.detail_item_download_info_deleted_expires_x, formatDateShort(attachment.expires)))
                } else {
                    infos.add(context.getString(R.string.detail_item_download_info_deleted))
                }
            } else if (failed) {
                if (expired) {
                    infos.add(context.getString(R.string.detail_item_download_info_download_failed_expired))
                } else if (expires) {
                    infos.add(context.getString(R.string.detail_item_download_info_download_failed_expires_x, formatDateShort(attachment.expires)))
                } else {
                    infos.add(context.getString(R.string.detail_item_download_info_download_failed))
                }
            }
            return if (infos.isNotEmpty()) {
                "$name\n${infos.joinToString(", ")}"
            } else {
                name
            }
        }

        private fun maybeRenderActions(context: Context, notification: Notification) {
            serverActionsView.removeAllViews()
            if (notification.actions.isNullOrEmpty()) {
                serverActionsView.visibility = View.GONE
                return
            }
            serverActionsView.visibility = View.VISIBLE
            val actionsCount = minOf(notification.actions.size, 3) // per documentation, only 3 actions are available
            for (i in 0 until actionsCount) {
                val action = notification.actions[i]
                val label = formatActionLabel(action)
                val actionButton = createCardButton(context, label) { runAction(context, notification, action) }
                serverActionsView.addView(actionButton)
            }
        }

        private fun createCardButton(context: Context, label: String, onClick: () -> Boolean): View {
            // See https://stackoverflow.com/a/41139179/1440785
            val button = LayoutInflater.from(context).inflate(R.layout.button_action, null) as MaterialButton
            button.id = View.generateViewId()
            button.text = label
            button.setTextColor(Design.textPrimary(context))
            button.textSize = 13f
            // button_action has zero insets, so minHeight really renders at 48dp
            button.minHeight = Design.dp(context, 48)
            button.minWidth = Design.dp(context, 48)
            button.backgroundTintList = ColorStateList.valueOf(Design.surfaceNested(context))
            button.strokeColor = ColorStateList.valueOf(Design.border(context))
            button.strokeWidth = Design.dp(context, 1)
            button.cornerRadius = Design.dp(context, 12)
            button.setOnClickListener { onClick() }
            return button
        }

        private fun openFile(context: Context, attachment: Attachment): Boolean {
            if (!canOpenAttachment(attachment)) {
                Toast
                    .makeText(context, context.getString(R.string.detail_item_cannot_open_apk), Toast.LENGTH_LONG)
                    .show()
                return true
            }
            Log.d(TAG, "Opening file ${attachment.contentUri}")
            try {
                val contentUri = attachment.contentUri?.toUri()
                val intent = Intent(Intent.ACTION_VIEW, contentUri)
                intent.setDataAndType(contentUri, attachment.type ?: "application/octet-stream") // Required for Android <= P
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast
                    .makeText(context, context.getString(R.string.detail_item_cannot_open_not_found), Toast.LENGTH_LONG)
                    .show()
            } catch (e: Exception) {
                Toast
                    .makeText(context, context.getString(R.string.detail_item_cannot_open, e.message), Toast.LENGTH_LONG)
                    .show()
            }
            return true
        }

        private fun saveFile(context: Context, attachment: Attachment): Boolean {
            Log.d(TAG, "Copying file ${attachment.contentUri}")
            try {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, attachment.name)
                    if (attachment.type != null) {
                        put(MediaStore.MediaColumns.MIME_TYPE, attachment.type)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.MediaColumns.IS_DOWNLOAD, 1)
                        put(MediaStore.MediaColumns.IS_PENDING, 1) // While downloading
                    }
                }
                val inUri = attachment.contentUri!!.toUri()
                val inFile = resolver.openInputStream(inUri) ?: throw Exception("Cannot open input stream")
                val outUri = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                    val file = ensureSafeNewFile(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), attachment.name)
                    FileProvider.getUriForFile(context, DownloadAttachmentWorker.FILE_PROVIDER_AUTHORITY, file)
                } else {
                    val contentUri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
                    resolver.insert(contentUri, values) ?: throw Exception("Cannot insert content")
                }
                val outFile = resolver.openOutputStream(outUri) ?: throw Exception("Cannot open output stream")
                inFile.use { it.copyTo(outFile) }
                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                    values.clear() // See #116 to avoid "movement" error
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(outUri, values, null, null)
                }
                val actualName = fileName(context, outUri.toString(), attachment.name)
                Toast
                    .makeText(context, context.getString(R.string.detail_item_saved_successfully, actualName), Toast.LENGTH_LONG)
                    .show()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to save file: ${e.message}", e)
                Toast
                    .makeText(context, context.getString(R.string.detail_item_cannot_save, e.message), Toast.LENGTH_LONG)
                    .show()
            }
            return true
        }

        private fun deleteFile(context: Context, notification: Notification, attachment: Attachment): Boolean {
            try {
                val contentUri = attachment.contentUri!!.toUri()
                val resolver = context.applicationContext.contentResolver
                val deleted = resolver.delete(contentUri, null, null) > 0
                if (!deleted) throw Exception("no rows deleted")
                val newAttachment = attachment.copy(
                    contentUri = null,
                    progress = ATTACHMENT_PROGRESS_DELETED
                )
                val newNotification = notification.copy(attachment = newAttachment)
                GlobalScope.launch(Dispatchers.IO) {
                    repository.updateNotification(newNotification)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to update notification: ${e.message}", e)
                Toast
                    .makeText(context, context.getString(R.string.detail_item_cannot_delete, e.message), Toast.LENGTH_LONG)
                    .show()
            }
            return true
        }

        private fun downloadFile(context: Context, notification: Notification): Boolean {
            val requiresPermission = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_DENIED
            if (requiresPermission) {
                ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQUEST_CODE_WRITE_STORAGE_PERMISSION_FOR_DOWNLOAD)
                return true
            }
            DownloadManager.enqueue(context, notification.id, userAction = true, DownloadType.ATTACHMENT)
            return true
        }

        private fun cancelDownload(context: Context, notification: Notification): Boolean {
            DownloadManager.cancel(context, notification.id)
            return true
        }

        private fun runAction(context: Context, notification: Notification, action: Action): Boolean {
            when (action.action) {
                ACTION_VIEW -> runViewAction(context, action)
                ACTION_COPY -> runCopyAction(context, action)
                else -> runOtherUserAction(context, notification, action)
            }
            return true
        }

        private fun runViewAction(context: Context, action: Action) {
            try {
                val url = action.url ?: return
                val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to start activity from URL ${action.url}", e)
                val message = if (e is ActivityNotFoundException) action.url else e.message
                Toast
                    .makeText(context, context.getString(R.string.detail_item_cannot_open_url, message), Toast.LENGTH_LONG)
                    .show()
            }
        }

        private fun runCopyAction(context: Context, action: Action) {
            val value = action.value ?: return
            copyToClipboard(context, action.label, value)
        }

        private fun runOtherUserAction(context: Context, notification: Notification, action: Action) {
            val intent = Intent(context, NotificationService.UserActionBroadcastReceiver::class.java).apply {
                putExtra(NotificationService.BROADCAST_EXTRA_TYPE, NotificationService.BROADCAST_TYPE_USER_ACTION)
                putExtra(NotificationService.BROADCAST_EXTRA_NOTIFICATION_ID, notification.id)
                putExtra(NotificationService.BROADCAST_EXTRA_ACTION_ID, action.id)
            }
            context.sendBroadcast(intent)
        }

        private fun previewableImage(fileStat: FileInfo?): Boolean {
            return if (fileStat != null) fileStat.size <= IMAGE_PREVIEW_MAX_BYTES else false
        }
    }

    object DetailItemDiffCallback : DiffUtil.ItemCallback<DetailItem>() {
        override fun areItemsTheSame(oldItem: DetailItem, newItem: DetailItem): Boolean {
            return when {
                oldItem is DetailItem.DateSeparator && newItem is DetailItem.DateSeparator ->
                    oldItem.label == newItem.label
                oldItem is DetailItem.Card && newItem is DetailItem.Card ->
                    oldItem.notification.id == newItem.notification.id
                oldItem is DetailItem.Footer && newItem is DetailItem.Footer ->
                    oldItem.label == newItem.label
                oldItem is DetailItem.LoadMore && newItem is DetailItem.LoadMore ->
                    oldItem.label == newItem.label
                else -> false
            }
        }

        override fun areContentsTheSame(oldItem: DetailItem, newItem: DetailItem): Boolean {
            return oldItem == newItem
        }
    }

    companion object {
        const val TAG = "NtfyDetailAdapter"
        const val REQUEST_CODE_WRITE_STORAGE_PERMISSION_FOR_DOWNLOAD = 9876
        const val IMAGE_PREVIEW_MAX_BYTES = 5 * 1024 * 1024 // Too large images crash the app with "Canvas: trying to draw too large(233280000bytes) bitmap."
        private const val VIEW_TYPE_SEPARATOR = 0
        private const val VIEW_TYPE_CARD = 1
        private const val VIEW_TYPE_FOOTER = 2
        private const val VIEW_TYPE_LOAD_MORE = 3
        private const val MAX_TAG_PILLS = 4
        private const val SNOOZE_MINUTES = 15
    }
}
