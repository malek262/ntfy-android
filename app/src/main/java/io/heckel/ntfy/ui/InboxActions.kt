package io.heckel.ntfy.ui

import android.content.Context
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.msg.SnoozeManager
import io.heckel.ntfy.util.Log

/**
 * Shared inbox actions (acknowledge, snooze) used by the home feed, the channel view, the full
 * message reader and the full-screen alert. They touch the database and must be called from a
 * background dispatcher.
 */
object InboxActions {
    private const val TAG = "NtfyInboxActions"

    // Read: the message was opened. Its system notification is dismissed; it stays in the active queue.
    fun markRead(context: Context, repository: Repository, notification: Notification) {
        repository.markNotificationAsRead(notification.id)
        NotificationService(context).cancel(notification.notificationId)
        stopAlertSound(context)
    }

    // Acknowledge: mark as read and move the notification from the active queue to history
    fun acknowledge(context: Context, repository: Repository, notification: Notification) {
        repository.acknowledgeNotification(notification.id)
        NotificationService(context).cancel(notification.notificationId)
        stopAlertSound(context)
    }

    // Acknowledge every active notification of a subscription, or of all subscriptions if null
    fun acknowledgeAll(context: Context, repository: Repository, subscriptionId: Long? = null) {
        val systemNotificationIds = if (subscriptionId != null) {
            repository.getActiveSystemNotificationIds(subscriptionId)
        } else {
            repository.getActiveSystemNotificationIds()
        }
        if (subscriptionId != null) {
            repository.acknowledgeAllNotifications(subscriptionId)
        } else {
            repository.acknowledgeAllNotifications()
        }
        val notifier = NotificationService(context)
        systemNotificationIds.forEach { notifier.cancel(it) }
        stopAlertSound(context)
    }

    // Snooze: dismiss the alert now and re-display the notification locally after the delay
    fun snooze(context: Context, repository: Repository, notification: Notification, minutes: Int = SnoozeManager.DEFAULT_SNOOZE_MINUTES) {
        repository.markNotificationAsRead(notification.id)
        repository.setNotificationSnoozedUntil(notification.id, System.currentTimeMillis() / 1000 + minutes * 60L)
        NotificationService(context).cancel(notification.notificationId)
        stopAlertSound(context)
        SnoozeManager.schedule(context, notification.id, minutes)
    }

    fun stopAlertSound(context: Context) {
        try {
            Repository.getInstance(context).mediaPlayer.stop()
        } catch (e: Exception) {
            Log.d(TAG, "No insistent sound to stop: ${e.message}")
        }
    }
}
