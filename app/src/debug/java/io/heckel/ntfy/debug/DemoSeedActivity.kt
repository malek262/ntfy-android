package io.heckel.ntfy.debug

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import io.heckel.ntfy.app.Application
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.ui.BehaviorSettingsActivity
import io.heckel.ntfy.ui.DetailActivity
import io.heckel.ntfy.ui.FullScreenAlertActivity
import io.heckel.ntfy.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * Debug-only helper for the screenshot workflow: fills the database with sample subscriptions and
 * notifications, then opens the requested screen. Never part of a release build.
 *
 *   adb shell am start -n io.heckel.ntfy.debug/io.heckel.ntfy.debug.DemoSeedActivity --es screen home
 */
class DemoSeedActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = intent.getStringExtra(EXTRA_SCREEN) ?: SCREEN_HOME
        val topic = intent.getStringExtra(EXTRA_TOPIC) ?: TOPIC_URGENT
        val repository = (application as Application).repository
        CoroutineScope(Dispatchers.IO).launch {
            seed(repository)
            if (screen == "long-alert") {
                repository.addNotification(notification(
                    id = "demo-mixed-long-alert", subscriptionId = ID_LONG,
                    timestamp = System.currentTimeMillis() / 1000,
                    title = "تعذّر نشر الإصدار 3.7",
                    message = """
                        **الخدمة:** api-gateway
                        **الفرع:** feat/checkout-3.7
                        **العنوان:** 192.0.2.14:443
                        **الخطأ:** 503 (Service unavailable)
                        **التفاصيل:** توقّف النشر بعد ثلاث محاولات. ما زال الإصدار السابق يعمل على خادم الإنتاج.
                        **آخر فحص:** 12:45 UTC
                    """.trimIndent(), priority = 5, tags = "rotating_light"
                ))
            }
            withContext(Dispatchers.Main) {
                startTarget(screen, topic)
                finish()
            }
        }
    }

    private fun startTarget(screen: String, topic: String) {
        val intent = when (screen) {
            SCREEN_BEHAVIOR -> Intent(this, BehaviorSettingsActivity::class.java)
            "long-alert" -> Intent(this, FullScreenAlertActivity::class.java)
                .putExtra(NotificationService.EXTRA_NOTIFICATION_ID, "demo-mixed-long-alert")
            SCREEN_ALERT, "alert-ar" -> Intent(this, FullScreenAlertActivity::class.java)
                .putExtra(FullScreenAlertActivity.EXTRA_TEST, true)
                .putExtra(FullScreenAlertActivity.EXTRA_TEST_ARABIC, screen == "alert-ar")
            SCREEN_DETAIL -> Intent(this, DetailActivity::class.java)
                .putExtra(MainActivity.EXTRA_SUBSCRIPTION_ID, subscriptionIdFor(topic))
                .putExtra(MainActivity.EXTRA_SUBSCRIPTION_BASE_URL, BASE_URL)
                .putExtra(MainActivity.EXTRA_SUBSCRIPTION_TOPIC, topic)
                .putExtra(MainActivity.EXTRA_SUBSCRIPTION_DISPLAY_NAME, topic)
                .putExtra(MainActivity.EXTRA_SUBSCRIPTION_INSTANT, true)
                .putExtra(MainActivity.EXTRA_SUBSCRIPTION_MUTED_UNTIL, 0L)
            else -> Intent(this, MainActivity::class.java)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        applicationContext.startActivity(intent)
    }

    private suspend fun seed(repository: Repository) {
        subscriptions().forEach { subscription ->
            if (repository.getSubscription(subscription.baseUrl, subscription.topic) == null) {
                repository.addSubscription(subscription)
            }
        }
        notifications().forEach { repository.addNotification(it) }
        // The demo message ids are synthetic, and the server rejects them as a `since` value.
        // Starting from "all" keeps the connection alive so the status pill shows Live.
        subscriptions().forEach { subscription ->
            repository.getSubscription(subscription.baseUrl, subscription.topic)?.let { existing ->
                repository.updateSubscription(existing.copy(lastNotificationId = null))
            }
        }
    }

    private fun subscriptions(): List<Subscription> = listOf(
        subscription(ID_URGENT, TOPIC_URGENT, null),
        subscription(ID_LONG, TOPIC_LONG, null),
        subscription(ID_NORMAL, TOPIC_NORMAL, "Build reports")
    )

    private fun subscription(id: Long, topic: String, displayName: String?) = Subscription(
        id = id,
        baseUrl = BASE_URL,
        topic = topic,
        instant = true,
        mutedUntil = 0L,
        minPriority = 1,
        autoDelete = 0L,
        insistent = -1,
        lastNotificationId = null,
        icon = null,
        upAppId = null,
        upConnectorToken = null,
        displayName = displayName,
        dedicatedChannels = false,
        accentColor = when (id) {
            ID_NORMAL -> "#7FA087"
            ID_LONG -> "#D9A066"
            else -> null
        },
        autoClearOverride = -1,
        alertModeOverride = -1
    )

    private fun notifications(): List<Notification> {
        val now = System.currentTimeMillis() / 1000
        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis / 1000
        val yesterdayEvening = startOfToday - 3600
        val yesterdayAfternoon = startOfToday - 5 * 3600
        val twoDaysAgo = startOfToday - 30 * 3600

        return listOf(
            // Today, newest first: the pinned urgent card and two unread rows.
            notification(
                id = "demo-urgent-today",
                subscriptionId = ID_URGENT,
                timestamp = now - 120,
                title = TOPIC_URGENT,
                message = """
                    **العنوان:** $TOPIC_URGENT
                    **الأولوية:** 5
                    **الحالة:** فشل نشر التحديث على خادم الإنتاج
                    **المدة:** 7 د
                    **الفرع:** feat/frontend-improvement
                """.trimIndent(),
                priority = 5,
                tags = "rotating_light,x"
            ),
            notification(
                id = "demo-urgent-high-today",
                subscriptionId = ID_URGENT,
                timestamp = now - 300,
                title = TOPIC_URGENT,
                message = """
                    **العنوان:** $TOPIC_URGENT
                    **الأولوية:** 4
                    **الحالة:** إعادة تشغيل الخدمة بعد التحديث
                    **الخدمة:** api-gateway
                """.trimIndent(),
                priority = 4,
                tags = "white_check_mark"
            ),
            notification(
                id = "demo-urgent-normal-today",
                subscriptionId = ID_URGENT,
                timestamp = now - 900,
                title = TOPIC_URGENT,
                message = """
                    **العنوان:** $TOPIC_URGENT
                    **الأولوية:** 3
                    **الحالة:** اكتمل النسخ الاحتياطي
                    **المدة:** 12 د
                """.trimIndent(),
                priority = 3,
                tags = "rotating_light",
                read = true
            ),
            notification(
                id = "demo-high-today",
                subscriptionId = ID_LONG,
                timestamp = now - 600,
                title = TOPIC_LONG,
                message = """
                    **العنوان:** $TOPIC_LONG
                    **الأولوية:** 4
                    **المدة:** 2 د
                    **الحالة:** قيد المراجعة
                """.trimIndent(),
                priority = 4,
                tags = "white_check_mark"
            ),
            notification(
                id = "demo-normal-today",
                subscriptionId = ID_NORMAL,
                timestamp = now - 1500,
                title = TOPIC_NORMAL,
                message = """
                    **العنوان:** $TOPIC_NORMAL
                    **الأولوية:** 3
                    **Status:** Build completed
                    **المدة:** 4 د
                """.trimIndent(),
                priority = 3,
                tags = "rotating_light",
                read = true
            ),
            // Yesterday: history entries, mixed languages and priorities.
            notification(
                id = "demo-urgent-yesterday",
                subscriptionId = ID_URGENT,
                timestamp = yesterdayEvening,
                title = "provider.internal",
                message = """
                    **الحالة:** تحليل ومقارنة تطبيق الوسائط
                    **المشروع:** streambert
                    **الخطأ:** provider.internal: Service temporarily unavailable
                """.trimIndent(),
                priority = 5,
                tags = "rotating_light,x",
                read = true,
                acknowledged = true,
                archived = true
            ),
            notification(
                id = "demo-high-yesterday",
                subscriptionId = ID_LONG,
                timestamp = yesterdayAfternoon,
                title = "Streambert",
                message = """
                    **الحالة:** تم إصلاح إعادة التشغيل في Streambert
                    جرب الآن، الأخطاء والمسارات وصفحة الحالة في التحديث.
                """.trimIndent(),
                priority = 4,
                tags = "white_check_mark",
                read = true,
                acknowledged = true,
                archived = true
            ),
            notification(
                id = "demo-normal-two-days",
                subscriptionId = ID_NORMAL,
                timestamp = twoDaysAgo,
                title = "Deploy finished",
                message = "Build `07dc266` deployed to production in 4m 12s.",
                priority = 3,
                tags = "white_check_mark",
                read = true,
                acknowledged = true,
                archived = true
            )
        )
    }

    private fun notification(
        id: String,
        subscriptionId: Long,
        timestamp: Long,
        title: String,
        message: String,
        priority: Int,
        tags: String,
        read: Boolean = false,
        acknowledged: Boolean = false,
        archived: Boolean = false
    ) = Notification(
        id = id,
        subscriptionId = subscriptionId,
        timestamp = timestamp,
        sequenceId = "",
        title = title,
        message = message,
        contentType = "text/markdown",
        encoding = "",
        notificationId = 0,
        priority = priority,
        tags = tags,
        click = "",
        icon = null,
        actions = null,
        attachment = null,
        deleted = false,
        isRead = read,
        readAt = if (read) timestamp else 0L,
        isAcknowledged = acknowledged,
        isArchived = archived,
        snoozedUntil = 0L
    )

    private fun subscriptionIdFor(topic: String): Long = when (topic) {
        TOPIC_LONG -> ID_LONG
        TOPIC_NORMAL -> ID_NORMAL
        else -> ID_URGENT
    }

    companion object {
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_TOPIC = "topic"

        const val SCREEN_HOME = "home"
        const val SCREEN_BEHAVIOR = "behavior"
        const val SCREEN_DETAIL = "detail"
        const val SCREEN_ALERT = "alert"

        const val BASE_URL = "https://ntfy.sh"
        const val TOPIC_URGENT = "demo-urgent-alerts-7f3k"
        const val TOPIC_LONG = "demo-notveryimportant-long-16HshDH"
        const val TOPIC_NORMAL = "demo-normal-stream-2x9"

        const val ID_URGENT = 1001L
        const val ID_LONG = 1002L
        const val ID_NORMAL = 1003L
    }
}
