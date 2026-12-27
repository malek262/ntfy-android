package io.heckel.ntfy.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import io.heckel.ntfy.R
import io.heckel.ntfy.app.Application
import io.heckel.ntfy.db.Action
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.msg.DownloadManager
import io.heckel.ntfy.msg.DownloadType
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.util.Log
import io.heckel.ntfy.util.MarkwonFactory
import io.heckel.ntfy.util.MessagePreview
import io.heckel.ntfy.util.copyToClipboard
import io.heckel.ntfy.util.decodeMessage
import io.heckel.ntfy.util.displayName
import io.heckel.ntfy.util.formatActionLabel
import io.heckel.ntfy.util.splitTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-message reader. Shows the complete, un-truncated message with channel name, exact
 * timestamp, priority, tags, attachment and the action bar (acknowledge, copy, share, server actions).
 *
 * Opening the reader marks the message as read. If "auto-clear on open" applies to the channel,
 * the message is acknowledged (moved to history) when the reader is dismissed.
 */
class MessageReaderSheet : BottomSheetDialogFragment() {
    private val repository by lazy { Repository.getInstance(requireContext()) }
    private var notificationId: String? = null
    private var acknowledged = false
    private var autoClearOnOpen = false

    private lateinit var priorityPill: TextView
    private lateinit var channelChip: View
    private lateinit var channelName: TextView
    private lateinit var closeButton: View
    private lateinit var title: TextView
    private lateinit var timestamp: TextView
    private lateinit var tagsScroll: View
    private lateinit var tags: ViewGroup
    private lateinit var message: TextView
    private lateinit var attachmentRow: View
    private lateinit var attachmentName: TextView
    private lateinit var attachmentButton: MaterialButton
    private lateinit var acknowledgeButton: MaterialButton
    private lateinit var copyButton: MaterialButton
    private lateinit var shareButton: MaterialButton
    private lateinit var serverActionsScroll: View
    private lateinit var serverActions: ViewGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NORMAL, R.style.ExecBottomSheetTheme)
        notificationId = arguments?.getString(ARG_NOTIFICATION_ID)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.sheet_message_reader, container, false)
        priorityPill = view.findViewById(R.id.reader_priority_pill)
        channelChip = view.findViewById(R.id.reader_channel_chip)
        channelName = view.findViewById(R.id.reader_channel_name)
        closeButton = view.findViewById(R.id.reader_close)
        title = view.findViewById(R.id.reader_title)
        timestamp = view.findViewById(R.id.reader_timestamp)
        tagsScroll = view.findViewById(R.id.reader_tags_scroll)
        tags = view.findViewById(R.id.reader_tags)
        message = view.findViewById(R.id.reader_message)
        attachmentRow = view.findViewById(R.id.reader_attachment)
        attachmentName = view.findViewById(R.id.reader_attachment_name)
        attachmentButton = view.findViewById(R.id.reader_attachment_button)
        acknowledgeButton = view.findViewById(R.id.reader_acknowledge)
        copyButton = view.findViewById(R.id.reader_copy)
        shareButton = view.findViewById(R.id.reader_share)
        serverActionsScroll = view.findViewById(R.id.reader_server_actions_scroll)
        serverActions = view.findViewById(R.id.reader_server_actions)

        closeButton.setOnClickListener { dismiss() }
        if (resources.configuration.fontScale > 1.25f || resources.configuration.screenWidthDp < 360) {
            listOf(copyButton to R.drawable.ic_content_copy_white_24dp, shareButton to R.drawable.reader_ic_share).forEach { (button, icon) ->
                button.contentDescription = button.text
                button.tooltipText = button.text
                button.text = null
                button.setIconResource(icon)
                button.iconTint = ColorStateList.valueOf(Design.textPrimary(requireContext()))
                button.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                button.iconPadding = 0
                button.iconSize = Design.dp(requireContext(), 20)
            }
        }

        // The action row must not sit flush against the system navigation bar
        val basePadding = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(bottom = basePadding + systemBars.bottom)
            insets
        }
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val id = notificationId
        if (id == null) {
            dismissAllowingStateLoss()
            return
        }
        val repository = this.repository // Resolve on the main thread, not from the IO dispatcher
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val notification = repository.getNotification(id) ?: return@withContext null
                val subscription = repository.getSubscription(notification.subscriptionId)
                InboxActions.markRead(appContext, repository, notification)
                Triple(notification, subscription, subscription != null && repository.isAutoClearOnOpen(subscription))
            }
            if (loaded == null || !isAdded) {
                dismissAllowingStateLoss()
                return@launch
            }
            autoClearOnOpen = loaded.third
            bind(loaded.first, loaded.second)
        }
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog as? BottomSheetDialog ?: return
        dialog.behavior.maxHeight = (resources.displayMetrics.heightPixels * 0.9f).toInt()
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        val context = context ?: return
        // The content behind the sheet must not stay readable: use the 60% sheet scrim token
        val scrim = ContextCompat.getColor(context, R.color.exec_scrim_sheet)
        dialog.window?.setDimAmount(Color.alpha(scrim) / 255f)

        // 28dp top corners on the sheet surface
        val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (sheet != null) {
            val radius = Design.dp(context, 28).toFloat()
            sheet.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
                setColor(Design.surface(context))
            }
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        val id = notificationId
        if (id == null || !autoClearOnOpen || acknowledged) {
            return
        }
        // "Auto-clear on open": the user finished viewing the message, move it to history
        val app = context?.applicationContext as? Application ?: return
        app.ioScope.launch {
            val notification = repository.getNotification(id) ?: return@launch
            if (!notification.isArchived) {
                InboxActions.acknowledge(app, repository, notification)
            }
        }
    }

    private fun bind(notification: Notification, subscription: Subscription?) {
        val context = requireContext()
        val appBaseUrl = context.getString(R.string.app_base_url)

        // Priority sits in the meta row next to the timestamp, using the canonical badge
        ChannelBadgeKit.bindPriorityBadge(priorityPill, notification.priority)

        val name = subscription?.let { displayName(appBaseUrl, it) } ?: ""
        channelName.text = name
        channelChip.isVisible = subscription != null
        view?.findViewById<View>(R.id.reader_channel_overline)?.isVisible = subscription != null
        channelChip.contentDescription = getString(R.string.exec_reader_open_channel_description, name)
        channelChip.setOnClickListener {
            val sub = subscription ?: return@setOnClickListener
            val intent = Intent(context, DetailActivity::class.java)
            intent.putExtra(MainActivity.EXTRA_SUBSCRIPTION_ID, sub.id)
            intent.putExtra(MainActivity.EXTRA_SUBSCRIPTION_BASE_URL, sub.baseUrl)
            intent.putExtra(MainActivity.EXTRA_SUBSCRIPTION_TOPIC, sub.topic)
            intent.putExtra(MainActivity.EXTRA_SUBSCRIPTION_DISPLAY_NAME, displayName(appBaseUrl, sub))
            intent.putExtra(MainActivity.EXTRA_SUBSCRIPTION_INSTANT, sub.instant)
            intent.putExtra(MainActivity.EXTRA_SUBSCRIPTION_MUTED_UNTIL, sub.mutedUntil)
            startActivity(intent)
            dismiss()
        }

        val content = MessagePreview.present(notification.title, decodeMessage(notification), name,
            subscription?.topic.orEmpty(), notification.priority)
        title.text = content.title
        title.isVisible = !content.title.isNullOrBlank()
        acknowledgeButton.isVisible = !notification.isArchived && !notification.isAcknowledged
        view?.findViewById<TextView>(R.id.reader_status)?.apply {
            isVisible = autoClearOnOpen || !acknowledgeButton.isVisible
            setText(when {
                notification.isAcknowledged -> R.string.channel_acknowledged
                notification.isArchived -> R.string.channel_archived
                else -> R.string.channel_reader_auto_hint
            })
        }
        timestamp.text = Design.formatExact(context, notification.timestamp)

        // Single-character tags read as a close button and are dropped
        val tagList = MessagePreview.visibleTags(splitTags(notification.tags)).take(MAX_TAGS)
        tagsScroll.isVisible = tagList.isNotEmpty()
        tags.removeAllViews()
        tagList.forEach { tag ->
            tags.addView(ChannelBadgeKit.tagChip(context, tag, marginEndDp = 6))
        }

        // Always render through Markwon: the server does not reliably flag markdown, and raw
        // `**` markers must never be visible.
        message.autoLinkMask = 0
        message.isVisible = content.details.isNotBlank()
        MarkwonFactory.createForMessage(context).setMarkdown(message, content.displayDetails)

        bindAttachment(notification)
        bindActions(notification)
    }

    private fun bindAttachment(notification: Notification) {
        val attachment = notification.attachment
        attachmentRow.isVisible = attachment != null
        if (attachment == null) {
            return
        }
        attachmentName.text = attachment.name
        val downloaded = !attachment.contentUri.isNullOrEmpty()
        attachmentButton.text = getString(
            if (downloaded) R.string.exec_reader_attachment_open else R.string.exec_reader_attachment_download
        )
        attachmentButton.setOnClickListener {
            val context = context ?: return@setOnClickListener
            if (downloaded) {
                openAttachment(context, attachment.contentUri!!, attachment.type)
            } else {
                DownloadManager.enqueue(context, notification.id, userAction = true, type = DownloadType.ATTACHMENT)
                Toast.makeText(context, R.string.exec_reader_attachment_downloading, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openAttachment(context: Context, contentUri: String, mimeType: String?) {
        try {
            val uri = contentUri.toUri()
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.exec_reader_attachment_open)))
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open attachment $contentUri", e)
            Toast.makeText(context, R.string.exec_reader_attachment_open_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun bindActions(notification: Notification) {
        val context = requireContext()
        acknowledgeButton.setOnClickListener {
            acknowledged = true
            val app = context.applicationContext
            (app as? Application)?.ioScope?.launch {
                InboxActions.acknowledge(app, repository, notification)
            }
            Toast.makeText(context, R.string.exec_acknowledged_toast, Toast.LENGTH_SHORT).show()
            dismiss()
        }
        copyButton.setOnClickListener {
            copyToClipboard(context, notification.title.ifEmpty { notification.id }, fullText(notification))
            Toast.makeText(context, R.string.exec_copied_toast, Toast.LENGTH_SHORT).show()
        }
        shareButton.setOnClickListener {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, fullText(notification))
                if (notification.title.isNotEmpty()) {
                    putExtra(Intent.EXTRA_SUBJECT, notification.title)
                }
            }
            startActivity(Intent.createChooser(sendIntent, getString(R.string.exec_reader_share)))
        }

        val actions = notification.actions.orEmpty().take(MAX_SERVER_ACTIONS)
        serverActionsScroll.isVisible = actions.isNotEmpty()
        serverActions.removeAllViews()
        actions.forEach { action ->
            // button_action has zero insets, so the 48dp minimum really renders at 48dp
            val button = LayoutInflater.from(context).inflate(R.layout.button_action, null) as MaterialButton
            button.text = formatActionLabel(action)
            button.isAllCaps = false
            button.setTextColor(Design.textPrimary(context))
            button.strokeColor = ColorStateList.valueOf(Design.border(context))
            button.strokeWidth = Design.dp(context, 1)
            button.backgroundTintList = ColorStateList.valueOf(Design.surfaceNested(context))
            button.cornerRadius = Design.dp(context, 12)
            button.minHeight = Design.dp(context, 48)
            button.minWidth = Design.dp(context, 48)
            button.setOnClickListener { runServerAction(context, notification, action) }
            val params = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.marginEnd = Design.dp(context, 8)
            serverActions.addView(button, params)
        }
    }

    private fun runServerAction(context: Context, notification: Notification, action: Action) {
        when (action.action) {
            NotificationService.ACTION_VIEW -> {
                try {
                    val url = action.url ?: return
                    startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to start activity from URL ${action.url}", e)
                    val message = if (e is ActivityNotFoundException) action.url else e.message
                    Toast.makeText(context, getString(R.string.detail_item_cannot_open_url, message), Toast.LENGTH_LONG).show()
                }
            }
            NotificationService.ACTION_COPY -> {
                val value = action.value ?: return
                copyToClipboard(context, action.label, value)
            }
            else -> {
                val intent = Intent(context, NotificationService.UserActionBroadcastReceiver::class.java).apply {
                    putExtra(NotificationService.BROADCAST_EXTRA_TYPE, NotificationService.BROADCAST_TYPE_USER_ACTION)
                    putExtra(NotificationService.BROADCAST_EXTRA_NOTIFICATION_ID, notification.id)
                    putExtra(NotificationService.BROADCAST_EXTRA_ACTION_ID, action.id)
                }
                context.sendBroadcast(intent)
            }
        }
    }

    private fun fullText(notification: Notification): String {
        val body = decodeMessage(notification)
        return if (notification.title.isNotEmpty()) "${notification.title}\n\n$body" else body
    }

    companion object {
        const val TAG = "MessageReaderSheet"
        private const val ARG_NOTIFICATION_ID = "notificationId"
        private const val MAX_TAGS = 8
        private const val MAX_SERVER_ACTIONS = 3

        fun show(fragmentManager: FragmentManager, notificationId: String) {
            if (fragmentManager.findFragmentByTag(TAG) != null) {
                return
            }
            val sheet = MessageReaderSheet()
            sheet.arguments = Bundle().apply { putString(ARG_NOTIFICATION_ID, notificationId) }
            // commitAllowingStateLoss: showing must not crash if the activity already saved state
            fragmentManager.beginTransaction().add(sheet, TAG).commitAllowingStateLoss()
        }
    }
}
