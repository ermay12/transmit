package app.transmit.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.transmit.app
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Translates a newly received message, or the user's message someone just reacted to, then refreshes the
 * conversation's notification without re-alerting.
 */
class IncomingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val threadId = inputData.getLong(KEY_THREAD, -1)
        val key = inputData.getString(KEY_MESSAGE) ?: return Result.success()
        val container = applicationContext.app.container
        val translations = container.live.current.translations
        withTimeoutOrNull(60_000) {
            if (inputData.getBoolean(KEY_REACTED_TO, false)) translations.translateReactedTo(threadId, key)
            else translations.translateIncoming(threadId, key)
        }
        container.notifier.showThread(threadId, alert = false)
        return Result.success()
    }

    companion object {
        private const val KEY_THREAD = "thread"
        private const val KEY_MESSAGE = "key"
        private const val KEY_REACTED_TO = "reactedTo"

        /** [key] just came in. */
        fun enqueue(context: Context, threadId: Long, key: String) = enqueue(context, threadId, key, reactedTo = false)

        /** Someone just reacted to the user's message [key]. */
        fun enqueueReactedTo(context: Context, threadId: Long, key: String) = enqueue(context, threadId, key, reactedTo = true)

        private fun enqueue(context: Context, threadId: Long, key: String, reactedTo: Boolean) {
            val request = OneTimeWorkRequestBuilder<IncomingWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workDataOf(KEY_THREAD to threadId, KEY_MESSAGE to key, KEY_REACTED_TO to reactedTo))
                .build()
            val name = if (reactedTo) "reacted-$key" else "incoming-$key"
            WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
        }
    }
}
