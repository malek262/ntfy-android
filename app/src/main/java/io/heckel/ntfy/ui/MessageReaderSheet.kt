package io.heckel.ntfy.ui

import android.content.ActivityNotFoundException
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.text.util.Linkify
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import io.heckel.ntfy.R
import io.heckel.ntfy.app.Application
import io.heckel.ntfy.databinding.SheetMessageReaderBinding
import io.heckel.ntfy.db.Action
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.db.isMarkdown
import io.heckel.ntfy.msg.DownloadManager
import io.heckel.ntfy.msg.DownloadType
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.util.Log
import io.heckel.ntfy.util.MarkwonFactory
import io.heckel.ntfy.util.copyToClipboard
import io.heckel.ntfy.util.decodeMessage
import io.heckel.ntfy.util.displayName
import io.heckel.ntfy.util.formatActionLabel
import io.heckel.ntfy.util.splitTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.betterlinkmovementmethod.BetterLinkMovementMethod

/**
 * Full-message reader. Shows the complete, un-truncated message with channel name, exact
 * timestamp, priority, tags, attachment and the action bar (acknowledge, copy, share, server actions).
 *
 * Opening the reader marks the message as read. If "auto-clear on open" applies to the channel,
 * the message is acknowledged (moved to history) when the reader is dismissed.
 */
class MessageReaderSheet : BottomSheetDialogFragment() {
    private var _binding: SheetMessageReaderBinding? = null
    private val binding get() = _binding!!
    private val repository by lazy { Repository.getInstance(requireContext()) }
    private var notificationId: String? = null
    private var acknowledged = false
    private var autoClearOnOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NORMAL, R.style.ExecBottomSheetTheme)
        notificationId = arguments?.getString(ARG_NOTIFICATION_ID)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = SheetMessageReaderBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val id = notificationId
        if (id == null) {
            dismissAllowingStateLoss()
            return
        }
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val notification = repository.getNotification(id) ?: return@withContext null
                val subscription = repository.getSubscription(notification.subscriptionId)
                repository.markNotificationAsRead(id)
                Triple(notification, subscription, subscription != null && repository.isAutoClearOnOpen(subscription))
            }
            if (loaded == null || _binding == null) {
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
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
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

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun bind(notification: Notification, subscription: Subscription?) {
        val context = requireContext()
        val appBaseUrl = context.getString(R.string.app_base_url)

        binding.readerPriorityBar.background.setTint(Design.priorityColor(context, notification.priority))
        binding.readerPriorityPill.text = Design.priorityLabel(context, notification.priority)
        binding.readerPriorityPill.setTextColor(Design.priorityColor(context, notification.priority))
        binding.readerChannelName.text = subscription?.let { displayName(appBaseUrl, it) } ?: ""
        binding.readerChannelName.isVisible = subscription != null
        binding.readerTitle.text = notification.title
        binding.readerTitle.isVisible = notification.title.isNotEmpty()
        binding.readerTimestamp.text = Design.formatExact(context, notification.timestamp)

        val tags = splitTags(notification.tags).take(MAX_TAGS)
        binding.readerTagsScroll.isVisible = tags.isNotEmpty()
        binding.readerTags.removeAllViews()
        tags.forEach { tag ->
            val pill = TextView(context)
            pill.text = tag
            pill.setTextColor(Design.textSecondary(context))
            pill.textSize = 12f
            pill.setBackgroundResource(R.drawable.bg_exec_pill)
            val padding = Design.dp(context, 10)
            pill.setPadding(padding, Design.dp(context, 4), padding, Design.dp(context, 4))
            binding.readerTags.addView(pill)
        }

        val message = decodeMessage(notification)
        if (notification.isMarkdown()) {
            MarkwonFactory.createForMessage(context).setMarkdown(binding.readerMessage, message)
        } else {
            binding.readerMessage.text = message
            BetterLinkMovementMethod.linkify(Linkify.ALL, binding.readerMessage)
        }

        bindAttachment(notification)
        bindActions(notification)
    }

    private fun bindAttachment(notification: Notification) {
        val attachment = notification.attachment
        binding.readerAttachment.isVisible = attachment != null
        if (attachment == null) {
            return
        }
        binding.readerAttachmentName.text = attachment.name
        val downloaded = !attachment.contentUri.isNullOrEmpty()
        binding.readerAttachmentButton.text = context?.getString(
            if (downloaded) R.string.exec_reader_attachment_open else R.string.exec_reader_attachment_download
        )
        binding.readerAttachmentButton.setOnClickListener {
            val context = context ?: return@setOnClickListener
            if (downloaded) {
                openAttachment(context, attachment.contentUri!!, attachment.type)
            } else {
                DownloadManager.enqueue(context, notification.id, userAction = true, type = DownloadType.ATTACHMENT)
                Toast.makeText(context, R.string.exec_reader_attachment_downloading, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openAttachment(context: android.content.Context, contentUri: String, mimeType: String?) {
        try {
            val uri = contentUri.toUri()
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, attachmentChooserTitle(context)))
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open attachment $contentUri", e)
            Toast.makeText(context, R.string.exec_reader_attachment_open_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun attachmentChooserTitle(context: android.content.Context): String {
        return context.getString(R.string.exec_reader_attachment_open)
    }

    private fun bindActions(notification: Notification) {
        val context = requireContext()
        binding.readerAcknowledge.setOnClickListener {
            acknowledged = true
            val app = context.applicationContext
            (app as? Application)?.ioScope?.launch {
                InboxActions.acknowledge(app, repository, notification)
            }
            Toast.makeText(context, R.string.exec_acknowledged_toast, Toast.LENGTH_SHORT).show()
            dismiss()
        }
        binding.readerCopy.setOnClickListener {
            copyToClipboard(context, notification.title.ifEmpty { notification.id }, fullText(notification))
            Toast.makeText(context, R.string.exec_copied_toast, Toast.LENGTH_SHORT).show()
        }
        binding.readerShare.setOnClickListener {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, fullText(notification))
                if (notification.title.isNotEmpty()) {
                    putExtra(Intent.EXTRA_SUBJECT, notification.title)
                }
            }
            startActivity(Intent.createChooser(sendIntent, context.getString(R.string.exec_reader_share)))
        }

        val serverActions = notification.actions.orEmpty().take(MAX_SERVER_ACTIONS)
        binding.readerServerActionsScroll.isVisible = serverActions.isNotEmpty()
        binding.readerServerActions.removeAllViews()
        serverActions.forEach { action ->
            val button = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            button.text = formatActionLabel(action)
            button.isAllCaps = false
            button.setTextColor(Design.textPrimary(context))
            button.strokeColor = android.content.res.ColorStateList.valueOf(Design.border(context))
            button.cornerRadius = Design.dp(context, 10)
            button.setOnClickListener { runServerAction(context, notification, action) }
            val params = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.marginEnd = Design.dp(context, 8)
            binding.readerServerActions.addView(button, params)
        }
    }

    private fun runServerAction(context: android.content.Context, notification: Notification, action: Action) {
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
                    Toast.makeText(context, context.getString(R.string.detail_item_cannot_open_url, message), Toast.LENGTH_LONG).show()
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
            sheet.show(fragmentManager, TAG)
        }
    }
}
