package io.heckel.ntfy.msg

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.util.Log
import io.heckel.ntfy.util.deriveNotificationId

// Re-displays a snoozed notification when the snooze period is over. See SnoozeManager.
class SnoozeWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val notificationId = inputData.getString(INPUT_DATA_NOTIFICATION_ID) ?: return Result.failure()
        val repository = Repository.getInstance(context)
        val notification = repository.getNotification(notificationId) ?: return Result.success()
        repository.setNotificationSnoozedUntil(notificationId, 0)
        if (notification.deleted || notification.isArchived) {
            return Result.success()
        }
        val subscription = repository.getSubscription(notification.subscriptionId) ?: return Result.success()
        if (isMuted(repository, subscription)) {
            Log.d(TAG, "Not re-displaying snoozed notification $notificationId: muted")
            return Result.success()
        }
        // The system notification ID may have been reset when the notification was read; derive it again
        val systemNotificationId = if (notification.notificationId != 0) {
            notification.notificationId
        } else {
            deriveNotificationId(subscription.baseUrl, subscription.topic, notification.sequenceId.ifEmpty { notification.id })
        }
        val toDisplay = notification.copy(notificationId = systemNotificationId)
        if (toDisplay != notification) {
            repository.updateNotification(toDisplay)
        }
        NotificationService(context).display(subscription, toDisplay)
        return Result.success()
    }

    private fun isMuted(repository: Repository, subscription: Subscription): Boolean {
        if (repository.isGlobalMuted()) {
            return true
        }
        return subscription.mutedUntil == 1L || (subscription.mutedUntil > 1L && subscription.mutedUntil > System.currentTimeMillis() / 1000)
    }

    companion object {
        const val INPUT_DATA_NOTIFICATION_ID = "notificationId"
        private const val TAG = "NtfySnoozeWorker"
    }
}
