package io.heckel.ntfy.ui

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.util.Linkify
import android.view.View
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.db.isMarkdown
import io.heckel.ntfy.msg.AlertBehavior
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.util.Log
import io.heckel.ntfy.util.MarkwonFactory
import io.heckel.ntfy.util.decodeMessage
import io.heckel.ntfy.util.displayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.bettermovementmethod.BetterLinkMovementMethod

/**
 * Full-screen alert takeover for urgent notifications. Opened by the full-screen intent of the
 * system notification (see NotificationService), so it shows over the lock screen and turns the
 * screen on. Back press / finishing without an action only closes this alert; the system
 * notification stays.
 */
class FullScreenAlertActivity : AppCompatActivity() {
    private lateinit var repository: Repository
    private lateinit var notificationManager: NotificationManager
    private var notification: Notification? = null
    private var acting = false // Acknowledge or snooze is in flight; ignore further actions

    private lateinit var card: View
    private lateinit var priorityBar: View
    private lateinit var channelName: TextView
    private lateinit var priorityPill: TextView
    private lateinit var timestamp: TextView
    private lateinit var titleView: TextView
    private lateinit var messageScroll: ScrollView
    private lateinit var message: TextView
    private lateinit var allowFullScreenButton: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to request keyguard dismiss: ${e.message}")
            }
        }

        setContentView(R.layout.activity_full_screen_alert)
        repository = Repository.getInstance(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        card = findViewById(R.id.alert_card)
        priorityBar = findViewById(R.id.alert_priority_bar)
        channelName = findViewById(R.id.alert_channel_name)
        priorityPill = findViewById(R.id.alert_priority_pill)
        timestamp = findViewById(R.id.alert_timestamp)
        titleView = findViewById(R.id.alert_title)
        messageScroll = findViewById(R.id.alert_message_scroll)
        message = findViewById(R.id.alert_message)
        allowFullScreenButton = findViewById(R.id.alert_allow_full_screen)

        styleCard()

        findViewById<View>(R.id.alert_acknowledge).setOnClickListener { act { InboxActions.acknowledge(applicationContext, repository, it) } }
        findViewById<View>(R.id.alert_snooze).setOnClickListener { act { InboxActions.snooze(applicationContext, repository, it, SNOOZE_MINUTES) } }
        allowFullScreenButton.setOnClickListener { openFullScreenIntentSettings() }

        load()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        load()
    }

    override fun onResume() {
        super.onResume()
        updateFullScreenPermissionButton()
    }

    private fun load() {
        val notificationId = intent.getStringExtra(NotificationService.EXTRA_NOTIFICATION_ID)
        if (notificationId.isNullOrEmpty()) {
            Log.d(TAG, "No notification ID in intent, closing alert")
            finish()
            return
        }
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val n = repository.getNotification(notificationId)
                val s = n?.let { repository.getSubscription(it.subscriptionId) }
                if (n == null || s == null) null else Pair(n, s)
            }
            if (loaded == null) {
                Log.d(TAG, "Notification $notificationId or its subscription is gone, closing alert")
                finish()
                return@launch
            }
            val (n, s) = loaded
            if (n.deleted || n.isArchived) {
                Log.d(TAG, "Notification $notificationId is already archived or deleted, closing alert")
                finish()
                return@launch
            }
            notification = n
            bind(n, s)
        }
    }

    private fun bind(notification: Notification, subscription: Subscription) {
        val context = this
        val appBaseUrl = getString(R.string.app_base_url)
        val priority = AlertBehavior.normalizePriority(notification.priority)
        val priorityColor = Design.priorityColor(context, priority)

        priorityBar.background.setTint(priorityColor)
        priorityPill.text = Design.priorityLabel(context, priority)
        priorityPill.setTextColor(priorityColor)
        channelName.text = displayName(appBaseUrl, subscription)
        timestamp.text = Design.formatExact(context, notification.timestamp)
        titleView.text = notification.title
        titleView.visibility = if (notification.title.isEmpty()) View.GONE else View.VISIBLE

        val body = decodeMessage(notification)
        if (notification.isMarkdown()) {
            message.autoLinkMask = 0
            MarkwonFactory.createForMessage(context).setMarkdown(message, body)
        } else {
            message.autoLinkMask = Linkify.WEB_URLS
            message.text = body
            message.movementMethod = BetterLinkMovementMethod.getInstance()
        }
        capMessageHeight()

        updateFullScreenPermissionButton()
    }

    // The message area scrolls on its own; cap it so the actions always stay reachable
    private fun capMessageHeight() {
        val maxHeight = (resources.displayMetrics.heightPixels * MESSAGE_MAX_HEIGHT_FRACTION).toInt()
        message.post {
            if (message.height > maxHeight) {
                messageScroll.layoutParams = messageScroll.layoutParams.apply { height = maxHeight }
                messageScroll.requestLayout()
            }
        }
    }

    private fun styleCard() {
        card.background = GradientDrawable().apply {
            cornerRadius = Design.dp(this@FullScreenAlertActivity, CARD_RADIUS_DP).toFloat()
            setColor(Design.surface(this@FullScreenAlertActivity))
            setStroke(Design.dp(this@FullScreenAlertActivity, CARD_STROKE_DP), Design.border(this@FullScreenAlertActivity))
        }
    }

    private fun act(action: suspend (Notification) -> Unit) {
        val notification = this.notification ?: return
        if (acting) return
        acting = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { action(notification) }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to perform alert action: ${e.message}")
            }
            finish()
        }
    }

    private fun updateFullScreenPermissionButton() {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                !notificationManager.canUseFullScreenIntent()
        allowFullScreenButton.visibility = if (needsPermission) View.VISIBLE else View.GONE
    }

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open full-screen intent settings: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "NtfyFullScreenAlert"
        private const val SNOOZE_MINUTES = 15
        private const val CARD_RADIUS_DP = 16
        private const val CARD_STROKE_DP = 1
        private const val MESSAGE_MAX_HEIGHT_FRACTION = 0.4f
    }
}
