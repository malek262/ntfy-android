package io.heckel.ntfy.ui

import android.animation.Animator
import android.animation.ObjectAnimator
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.util.Linkify
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.db.isMarkdown
import io.heckel.ntfy.msg.AlertBehavior
import io.heckel.ntfy.msg.ApiService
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
    private var subscription: Subscription? = null
    private var previewMode = false
    private var acting = false // An action is in flight; ignore further actions
    private val animators = mutableListOf<Animator>()

    private lateinit var channelName: TextView
    private lateinit var titleView: TextView
    private lateinit var message: TextView
    private lateinit var meta: TextView
    private lateinit var bypassIcon: ImageView
    private lateinit var bypassText: TextView
    private lateinit var soundIcon: ImageView
    private lateinit var soundText: TextView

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

        channelName = findViewById(R.id.alert_channel_name)
        titleView = findViewById(R.id.alert_title)
        message = findViewById(R.id.alert_message)
        meta = findViewById(R.id.alert_meta)
        bypassIcon = findViewById(R.id.alert_status_bypass_icon)
        bypassText = findViewById(R.id.alert_status_bypass_text)
        soundIcon = findViewById(R.id.alert_status_sound_icon)
        soundText = findViewById(R.id.alert_status_sound_text)

        styleGlow()
        startAnimations()

        findViewById<View>(R.id.alert_silence).setOnClickListener { silence() }
        findViewById<View>(R.id.alert_acknowledge).setOnClickListener { acknowledge() }

        load()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acting = false
        load()
    }

    override fun onResume() {
        super.onResume()
        updateStatusRows(subscription)
    }

    override fun onDestroy() {
        animators.forEach { it.cancel() }
        animators.clear()
        super.onDestroy()
    }

    private fun load() {
        if (intent.getBooleanExtra(EXTRA_TEST, false)) {
            previewMode = true
            val sample = previewNotification()
            notification = sample
            subscription = null
            bind(sample, null)
            return
        }
        previewMode = false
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
            subscription = s
            bind(n, s)
        }
    }

    private fun bind(notification: Notification, subscription: Subscription?) {
        val context = this
        val priority = AlertBehavior.normalizePriority(notification.priority)

        channelName.text = if (subscription == null) {
            getString(R.string.alert_preview_channel)
        } else {
            displayName(getString(R.string.app_base_url), subscription)
        }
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

        val priorityLabel = Design.priorityLabel(context, priority).uppercase()
        val time = Design.formatExact(context, notification.timestamp)
        meta.text = getString(
            if (previewMode) R.string.alert_meta_preview_format else R.string.alert_meta_format,
            priority,
            priorityLabel,
            time
        )

        updateStatusRows(subscription)
    }

    private fun updateStatusRows(subscription: Subscription?) {
        val bypassAvailable = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                notificationManager.canUseFullScreenIntent()
        if (bypassAvailable) {
            bypassIcon.setImageResource(R.drawable.alert_ic_lock_open)
            bypassIcon.imageTintList = ColorStateList.valueOf(Design.textSecondary(this))
            bypassText.setText(R.string.alert_status_lockscreen_active)
        } else {
            bypassIcon.setImageResource(R.drawable.alert_ic_warning)
            bypassIcon.imageTintList = ColorStateList.valueOf(Design.warning(this))
            bypassText.setText(R.string.alert_status_lockscreen_unavailable)
        }

        val insistent = repository.getInsistentMaxPriorityEnabled() ||
                subscription?.insistent == Repository.INSISTENT_MAX_PRIORITY_ENABLED
        soundIcon.setImageResource(R.drawable.alert_ic_graphic_eq)
        soundIcon.imageTintList = ColorStateList.valueOf(Design.textSecondary(this))
        soundText.setText(if (insistent) R.string.alert_status_loop_sounding else R.string.alert_status_single_sound)
    }

    // Silence: stop the sound and drop the system notification, the message itself stays untouched
    private fun silence() {
        if (acting) return
        acting = true
        val notification = this.notification
        if (previewMode || notification == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    InboxActions.stopAlertSound(applicationContext)
                    NotificationService(applicationContext).cancel(notification)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to silence the alert: ${e.message}")
            }
            finish()
        }
    }

    // Acknowledge: mark as read, move the message to history and stop the sound
    private fun acknowledge() {
        if (acting) return
        acting = true
        val notification = this.notification
        if (previewMode || notification == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    InboxActions.acknowledge(applicationContext, repository, notification)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to acknowledge the alert: ${e.message}")
            }
            finish()
        }
    }

    private fun previewNotification() = Notification(
        id = PREVIEW_NOTIFICATION_ID,
        subscriptionId = 0L,
        timestamp = System.currentTimeMillis() / 1000,
        sequenceId = "",
        title = getString(R.string.alert_preview_title),
        message = getString(R.string.alert_preview_message),
        contentType = "",
        encoding = "",
        notificationId = 0,
        priority = 5,
        tags = "",
        click = "",
        icon = null,
        actions = null,
        attachment = null,
        deleted = false,
        isRead = false,
        readAt = 0L,
        isAcknowledged = false,
        isArchived = false,
        snoozedUntil = 0L,
        event = ApiService.EVENT_MESSAGE
    )

    private fun styleGlow() {
        val glow = findViewById<View>(R.id.alert_glow)
        val base = Design.priorityUrgentContainer(this) and 0x00FFFFFF
        val start = base or (GLOW_ALPHA shl 24)
        glow.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(start, base)
        ).apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = Design.dp(this@FullScreenAlertActivity, GLOW_RADIUS_DP).toFloat()
        }
    }

    private fun startAnimations() {
        animators += pulseRing(findViewById(R.id.alert_ring_middle), RING_MIDDLE_SCALE, RING_MIDDLE_ALPHA, 0L)
        animators += pulseRing(findViewById(R.id.alert_ring_outer), RING_OUTER_SCALE, RING_OUTER_ALPHA, RING_OUTER_DELAY_MS)
        animators += ObjectAnimator.ofFloat(findViewById<View>(R.id.alert_bell), View.ROTATION, -BELL_SHAKE_DEGREES, BELL_SHAKE_DEGREES, 0f).apply {
            duration = BELL_SHAKE_DURATION_MS
            startDelay = BELL_SHAKE_PERIOD_MS - BELL_SHAKE_DURATION_MS
            repeatCount = ObjectAnimator.INFINITE
        }
        animators += pulseHalo(findViewById(R.id.alert_silence_halo))
        animators += pulseHalo(findViewById(R.id.alert_acknowledge_halo))
        animators.forEach { it.start() }
    }

    private fun pulseRing(view: View, toScale: Float, fromAlpha: Float, delay: Long): List<Animator> {
        view.alpha = fromAlpha
        return listOf(
            ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, toScale),
            ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, toScale),
            ObjectAnimator.ofFloat(view, View.ALPHA, fromAlpha, 0f)
        ).map {
            it.duration = RING_PERIOD_MS
            it.startDelay = delay
            it.repeatCount = ObjectAnimator.INFINITE
            it.interpolator = DecelerateInterpolator()
            it
        }
    }

    private fun pulseHalo(view: View): List<Animator> {
        view.alpha = HALO_ALPHA
        return listOf(
            ObjectAnimator.ofFloat(view, View.ALPHA, HALO_ALPHA, 0f),
            ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, HALO_SCALE),
            ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, HALO_SCALE)
        ).map {
            it.duration = HALO_HALF_PERIOD_MS
            it.repeatCount = ObjectAnimator.INFINITE
            it.repeatMode = ObjectAnimator.REVERSE
            it
        }
    }

    companion object {
        private const val TAG = "NtfyFullScreenAlert"

        // Preview mode: no database access, no notification or message changes
        const val EXTRA_TEST = "io.heckel.ntfy.EXTRA_TEST"
        private const val PREVIEW_NOTIFICATION_ID = "preview"

        private const val GLOW_ALPHA = 51 // ~20%
        private const val GLOW_RADIUS_DP = 180

        private const val RING_PERIOD_MS = 2400L
        private const val RING_MIDDLE_SCALE = 1.25f
        private const val RING_MIDDLE_ALPHA = 0.5f
        private const val RING_OUTER_SCALE = 1.5f
        private const val RING_OUTER_ALPHA = 0.35f
        private const val RING_OUTER_DELAY_MS = 400L

        private const val BELL_SHAKE_DEGREES = 12f
        private const val BELL_SHAKE_DURATION_MS = 600L
        private const val BELL_SHAKE_PERIOD_MS = 2400L

        private const val HALO_ALPHA = 0.6f
        private const val HALO_SCALE = 1.08f
        private const val HALO_HALF_PERIOD_MS = 800L // One direction; reversed for a 1.6s cycle
    }
}
