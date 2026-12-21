package io.heckel.ntfy.msg

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

// Local re-scheduling of a notification ("snooze"): the system notification is dismissed now and
// shown again after the given delay, without involving the server.
object SnoozeManager {
    const val DEFAULT_SNOOZE_MINUTES = 15
    private const val WORK_NAME_PREFIX = "io.heckel.ntfy.SNOOZE_"

    fun schedule(context: Context, notificationId: String, minutes: Int = DEFAULT_SNOOZE_MINUTES) {
        val request = OneTimeWorkRequestBuilder<SnoozeWorker>()
            .setInputData(workDataOf(SnoozeWorker.INPUT_DATA_NOTIFICATION_ID to notificationId))
            .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME_PREFIX + notificationId, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(context: Context, notificationId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_PREFIX + notificationId)
    }
}
