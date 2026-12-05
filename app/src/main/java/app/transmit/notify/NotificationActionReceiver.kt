package app.transmit.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
import app.transmit.analytics.Analytics
import app.transmit.app
import app.transmit.smart.SmartActions
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = context.app.container
        if (intent.action == ACTION_DISMISSED_ALL) {
            container.notifier.allDismissed()
            return
        }
        val threadId = intent.getLongExtra(EXTRA_THREAD, -1)
        if (threadId < 0) return
        if (intent.action == ACTION_DISMISSED) {
            container.notifier.dismissed(threadId)
            return
        }
        if (intent.action == ACTION_COPY_CODE) {
            // The clipboard write happens right away, on the main thread; marking read can follow.
            SmartActions.copyCode(context, intent.getStringExtra(EXTRA_CODE) ?: return)
        }
        // Posted under the transport just left: the thread is another transport's, so nothing is sent or marked read.
        if (container.notifier.isStale(intent.getStringExtra(EXTRA_TRANSPORT))) {
            Log.i("NotificationAction", "Action from the other transport's notification ignored")
            container.notifier.cancel(threadId)
            return
        }
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
        val pending = goAsync()
        // The transport in use now: the notification is about one of its conversations.
        val live = container.live.current
        container.scope.launch {
            try {
                when (intent.action) {
                    ACTION_REPLY -> {
                        val text = reply?.trim().orEmpty()
                        val sent = text.isNotEmpty() && runCatching { live.sender.sendToThread(threadId, text) }
                            .onFailure { Log.w("NotificationAction", "Reply not sent", it) }.isSuccess
                        if (sent) {
                            // A reply from the notification is typed as is: nothing is translated.
                            Analytics.firstMessageSent(translated = false)
                            // The notification stays, with the reply after what it showed; then the chat counts as read.
                            container.notifier.replied(threadId, text)
                            live.messaging.markThreadRead(threadId)
                        } else {
                            container.notifier.replyNotSent(threadId)
                            if (text.isNotEmpty()) container.notifier.notifySendFailed(threadId)
                        }
                    }
                    ACTION_MARK_READ, ACTION_COPY_CODE -> {
                        live.messaging.markThreadRead(threadId)
                        container.notifier.cancel(threadId)
                    }
                }
            } catch (e: Exception) {
                Log.e("NotificationAction", "action failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "app.transmit.REPLY"
        const val ACTION_MARK_READ = "app.transmit.MARK_READ"
        const val ACTION_COPY_CODE = "app.transmit.COPY_CODE"
        const val ACTION_DISMISSED = "app.transmit.DISMISSED"
        const val ACTION_DISMISSED_ALL = "app.transmit.DISMISSED_ALL"
        const val EXTRA_THREAD = "thread_id"
        const val KEY_REPLY = "reply"
        const val EXTRA_CODE = "code"
        /** The transport the notification was posted under ([PostedUnder]). */
        const val EXTRA_TRANSPORT = "transport"
    }
}
