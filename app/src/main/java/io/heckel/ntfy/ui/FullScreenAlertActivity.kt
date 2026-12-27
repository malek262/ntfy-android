package io.heckel.ntfy.ui

import android.animation.Animator
import android.animation.ObjectAnimator
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.view.updateLayoutParams
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.db.isMarkdown
import io.heckel.ntfy.msg.ApiService
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.util.Log
import io.heckel.ntfy.util.MarkwonFactory
import io.heckel.ntfy.util.MessagePreview
import io.heckel.ntfy.util.decodeMessage
import io.heckel.ntfy.util.displayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen alert takeover for urgent notifications. Opened by the full-screen intent of the
 * system notification (see NotificationService), so it shows over the lock screen and turns the
 * screen on. Back press / finishing without an action only closes this alert; the system
 * notification stays.
 */
class FullScreenAlertActivity : AppCompatActivity() {
    private lateinit var repository: Repository
    private var notification: Notification? = null
    private var loadJob: kotlinx.coroutines.Job? = null
    private var previewMode = false
    private var acting = false // An action is in flight; ignore further actions
    private val animators = mutableListOf<Animator>()

    private lateinit var channelName: TextView
    private lateinit var titleView: TextView
    private lateinit var message: TextView
    private lateinit var metaTime: TextView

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

        // A takeover hides the system bars; it stays on the lock screen and turns the screen on.
        applyImmersive()

        setContentView(R.layout.activity_full_screen_alert)
        repository = Repository.getInstance(applicationContext)

        channelName = findViewById(R.id.alert_channel_name)
        titleView = findViewById(R.id.alert_title)
        message = findViewById(R.id.alert_message)
        metaTime = findViewById(R.id.alert_meta_time)
        applyWindowInsets()
        sizeBell()
        styleActions()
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
        applyImmersive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    override fun onDestroy() {
        animators.forEach { it.cancel() }
        animators.clear()
        super.onDestroy()
    }

    // Hide the status and navigation bars; a swipe brings them back transiently.
    private fun applyImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    // Keep the action labels above transient system bars even in immersive mode.
    private fun applyWindowInsets() {
        val scroll = findViewById<View>(R.id.alert_root)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(scroll)
    }

    private fun load() {
        loadJob?.cancel()
        notification = null
        findViewById<View>(R.id.alert_actions).visibility = View.INVISIBLE
        findViewById<View>(R.id.alert_scroll).apply {
            visibility = View.INVISIBLE
            scrollTo(0, 0)
        }
        if (intent.getBooleanExtra(EXTRA_TEST, false)) {
            previewMode = true
            val sample = previewNotification(intent.getBooleanExtra(EXTRA_TEST_ARABIC, false))
            notification = sample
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
        loadJob = lifecycleScope.launch {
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

    private fun bind(notification: Notification, subscription: Subscription?) {
        val name = subscription?.let { displayName(getString(R.string.app_base_url), it) }
            ?: getString(R.string.alert_preview_channel)
        val content = MessagePreview.present(notification.title, decodeMessage(notification), name,
            subscription?.topic.orEmpty(), notification.priority)
        val source = android.text.BidiFormatter.getInstance().unicodeWrap(name)
        val kind = findViewById<TextView>(R.id.alert_kind)
        kind.setText(when {
            previewMode -> R.string.alert_test_label
            notification.priority >= 5 -> R.string.alert_urgent_label
            else -> R.string.alert_general_label
        })
        kind.background = HomeShapes.rounded(this, 20, if (previewMode) Design.warning(this) else getColor(R.color.exec_error_tint))
        kind.setTextColor(if (previewMode) Design.background(this) else Design.priorityUrgentBorder(this))
        ViewCompat.setAccessibilityPaneTitle(findViewById(R.id.alert_root), kind.text)
        bindChannelMark(findViewById(R.id.alert_channel_mark), name, subscription?.accentColor)
        channelName.text = name
        channelName.contentDescription = getString(R.string.alert_source, source)
        titleView.text = content.title
        titleView.isVisible = !content.title.isNullOrBlank()
        titleView.textSize = if (content.title.orEmpty().length > 55) 24f else 28f
        ViewCompat.setAccessibilityHeading(titleView, true)
        message.isVisible = content.details.isNotBlank()
        // No links or other interactive spans on the lock screen.
        message.text = if (notification.isMarkdown() || content.details.startsWith("**")) {
            MarkwonFactory.createForMessage(this).toMarkdown(content.displayDetails).toString()
        } else {
            content.displayDetails
        }
        alignMessageDetails(titleView, message, content)
        metaTime.text = Design.formatExact(this, notification.timestamp)
        findViewById<View>(R.id.alert_silence).contentDescription = getString(
            if (previewMode) R.string.alert_action_silence else R.string.alert_silence_description)
        findViewById<View>(R.id.alert_acknowledge).contentDescription = getString(
            if (previewMode) R.string.alert_action_acknowledge else R.string.alert_ack_description)
        findViewById<View>(R.id.alert_scroll).isVisible = true
        findViewById<View>(R.id.alert_actions).isVisible = true
    }

    // Silence this alert: stop the sound and drop the system notification, the message stays untouched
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
                complete(notification, R.string.alert_silenced)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to silence the alert: ${e.message}")
                complete(notification, R.string.alert_failed)
            }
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
                complete(notification, R.string.exec_acknowledged_toast)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to acknowledge the alert: ${e.message}")
                complete(notification, R.string.alert_failed)
            }
        }
    }

    private fun complete(target: Notification, result: Int) {
        if (notification !== target || isDestroyed) return
        Toast.makeText(applicationContext, result, Toast.LENGTH_SHORT).show()
        if (result == R.string.alert_failed) acting = false else finish()
    }

    private fun previewNotification(arabic: Boolean) = Notification(
        id = PREVIEW_NOTIFICATION_ID,
        subscriptionId = 0L,
        timestamp = System.currentTimeMillis() / 1000,
        sequenceId = "",
        title = getString(if (arabic) R.string.alert_preview_title_arabic else R.string.alert_preview_title),
        message = getString(if (arabic) R.string.alert_preview_message_arabic else R.string.alert_preview_message),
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

    private fun sizeBell() {
        val config = resources.configuration
        val size = (config.screenHeightDp * 0.32f / config.fontScale.coerceAtLeast(1f)).toInt().coerceIn(70, 252)
        findViewById<View>(R.id.alert_aura).background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = Design.dp(this@FullScreenAlertActivity, (size * 0.85f).toInt()).toFloat()
            colors = intArrayOf(0xDCA62F20.toInt(), 0x6C902319, 0x00902319)
        }
        val block = findViewById<android.widget.FrameLayout>(R.id.alert_bell_block)
        block.layoutParams = block.layoutParams.apply {
            width = Design.dp(this@FullScreenAlertActivity, size)
            height = width
        }
        for (i in 0 until block.childCount) {
            val child = block.getChildAt(i)
            child.layoutParams = child.layoutParams.apply {
                width = (width * size / 200f).toInt()
                height = width
            }
        }
    }

    private fun styleActions() {
        val bar = findViewById<LinearLayout>(R.id.alert_actions)
        val config = resources.configuration
        val buttons = listOf(R.id.alert_silence, R.id.alert_acknowledge).map { findViewById<LinearLayout>(it) }
        val width = Design.dp(this, config.screenWidthDp - 44) / 2
        val stack = buttons.any { button ->
            (1..2).any { i ->
                val label = button.getChildAt(i) as TextView
                label.paint.measureText(label.text.toString()) + Design.dp(this, 16) > width
            }
        }
        if (stack) bar.orientation = LinearLayout.VERTICAL
        if (stack || config.screenHeightDp < 480) bar.setPadding(Design.dp(this, 12), Design.dp(this, 6), Design.dp(this, 12), Design.dp(this, 8))
        buttons.forEachIndexed { i, button ->
            button.background = HomeShapes.rounded(this, 18, if (i == 1) Design.accent(this) else Design.surfaceHigh(this))
            button.foreground = HomeShapes.ripple(this, 18)
            if (stack || config.screenHeightDp < 480) {
                button.orientation = LinearLayout.HORIZONTAL
                button.gravity = Gravity.CENTER
                button.minimumHeight = Design.dp(this, 56)
                button.setPadding(0, Design.dp(this, 6), 0, Design.dp(this, 6))
                button.getChildAt(1).updateLayoutParams<LinearLayout.LayoutParams> {
                    topMargin = 0
                    marginStart = Design.dp(this@FullScreenAlertActivity, 10)
                }
                button.getChildAt(2).isVisible = false
                if (stack) button.updateLayoutParams<LinearLayout.LayoutParams> {
                    this.width = LinearLayout.LayoutParams.MATCH_PARENT
                    weight = 0f
                    marginStart = 0
                    topMargin = i * Design.dp(this@FullScreenAlertActivity, 8)
                }
            }
        }
    }

    private fun startAnimations() {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return
        animators += pulseRing(findViewById(R.id.alert_ring_inner), 1.08f, 1f, 0L)
        // The rings stay visible in a still frame: they breathe between their base alpha and a
        // lower one instead of fading out completely.
        animators += pulseRing(findViewById(R.id.alert_ring_middle), RING_MIDDLE_SCALE, RING_MIDDLE_ALPHA, 200L)
        animators += pulseRing(findViewById(R.id.alert_ring_outer), RING_OUTER_SCALE, RING_OUTER_ALPHA, RING_OUTER_DELAY_MS)
        animators += ObjectAnimator.ofFloat(findViewById<View>(R.id.alert_bell), View.ROTATION,
            0f, -BELL_SHAKE_DEGREES, BELL_SHAKE_DEGREES, 0f).apply {
            interpolator = android.animation.TimeInterpolator { fraction -> (fraction * 4f).coerceAtMost(1f) }
            duration = BELL_SHAKE_PERIOD_MS
            repeatCount = ObjectAnimator.INFINITE
        }
        animators.forEach { it.start() }
    }

    private fun pulseRing(view: View, toScale: Float, baseAlpha: Float, delay: Long): List<Animator> {
        view.alpha = baseAlpha
        val lowAlpha = baseAlpha * RING_LOW_ALPHA_FACTOR
        return listOf(
            ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, toScale),
            ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, toScale),
            ObjectAnimator.ofFloat(view, View.ALPHA, baseAlpha, lowAlpha)
        ).map {
            it.duration = RING_PERIOD_MS
            it.startDelay = delay
            it.repeatCount = ObjectAnimator.INFINITE
            it.repeatMode = ObjectAnimator.REVERSE
            it.interpolator = DecelerateInterpolator()
            it
        }
    }

    companion object {
        private const val TAG = "NtfyFullScreenAlert"

        // Preview mode: no database access, no notification or message changes
        const val EXTRA_TEST = "io.heckel.ntfy.EXTRA_TEST"
        // Preview mode with an Arabic sample message, to verify RTL mirroring and direction
        const val EXTRA_TEST_ARABIC = "io.heckel.ntfy.EXTRA_TEST_ARABIC"
        private const val PREVIEW_NOTIFICATION_ID = "preview"

        private const val RING_PERIOD_MS = 1200L // One direction; reversed for a 2.4s cycle
        private const val RING_MIDDLE_SCALE = 1.12f
        private const val RING_MIDDLE_ALPHA = 0.62f
        private const val RING_OUTER_SCALE = 1.18f
        private const val RING_OUTER_ALPHA = 0.35f
        private const val RING_OUTER_DELAY_MS = 400L
        private const val RING_LOW_ALPHA_FACTOR = 0.45f

        private const val BELL_SHAKE_DEGREES = 7f
        private const val BELL_SHAKE_PERIOD_MS = 2400L

    }
}
