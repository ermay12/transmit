package app.transmit.sms

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import app.transmit.MainActivity
import app.transmit.app
import app.transmit.transport.SmsRole
import kotlinx.coroutines.launch
import java.io.File

/*
 * What Android requires of a default SMS app (and only sends to the default one): SMS_DELIVER, WAP_PUSH_DELIVER and
 * RESPOND_VIA_MESSAGE, plus the results of Transmit's own sends and downloads. Each is inert when Transmit isn't the
 * default SMS app: Android doesn't deliver the first three then, and the store refuses writes.
 */

private fun Intent.subscriptionId(): Int {
    val id = getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1)
    return if (id >= 0) id else getIntExtra("subscription", -1)
}

/** Runs [block] off the main thread, keeping the broadcast (and so the process) alive until it's done. */
private fun BroadcastReceiver.async(context: Context, block: suspend () -> Unit) {
    val pending = goAsync()
    context.app.container.scope.launch {
        try {
            block()
        } catch (e: Exception) {
            Log.e("SmsReceivers", "Handling a broadcast failed", e)
        } finally {
            pending.finish()
        }
    }
}

/** An SMS arrived. It's written to the phone's store here, before anything else, and only then announced. */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull()?.filterNotNull().orEmpty()
        if (parts.isEmpty()) return
        val sms = context.app.container.sms
        val stored = sms.incoming.storeSms(parts, intent.subscriptionId()) ?: return
        async(context) { sms.arrived(stored.threadId, stored.key) }
    }
}

/** An MMS was announced: it's stored as waiting, then downloaded. */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val data = intent.getByteArrayExtra("data") ?: return
        val subId = intent.subscriptionId()
        async(context) { context.app.container.sms.incoming.onWapPush(data, subId) }
    }
}

/** The results of sending an SMS: sent or failed, per part. Delivery reports aren't asked for. */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uri = intent.data?.buildUpon()?.fragment(null)?.build() ?: return
        val part = intent.getIntExtra(EXTRA_PART, 0)
        val count = intent.getIntExtra(EXTRA_COUNT, 1)
        val threadId = intent.getLongExtra(EXTRA_THREAD, -1)
        val result = resultCode
        val sender = context.app.container.sms.sender
        async(context) {
            when (intent.action) {
                ACTION_SENT -> sender.onSmsSent(
                    uri, threadId, part, count, ok = result == Activity.RESULT_OK,
                    error = intent.getIntExtra("errorCode", 0).takeIf { it != 0 } ?: result,
                )
            }
        }
    }

    companion object {
        const val ACTION_SENT = "app.transmit.sms.SMS_SENT"
        const val EXTRA_PART = "part"
        const val EXTRA_COUNT = "count"
        const val EXTRA_THREAD = "thread"
    }
}

/** The results of Transmit's MMS work through Android's MMS service: sent, downloaded, acknowledged. */
class MmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = resultCode
        val file = intent.getStringExtra(EXTRA_FILE)?.let(::File)
        val sms = context.app.container.sms
        async(context) {
            try {
                when (intent.action) {
                    ACTION_SENT -> intent.data?.let { uri ->
                        sms.sender.onMmsSent(uri, intent.getLongExtra(EXTRA_THREAD, -1), result, intent.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA))
                    }
                    // The MMSC's answer to the acknowledgement, for the log only.
                    ACTION_ACK_SENT -> Log.i(
                        "MmsDownloads",
                        "MMS acknowledgement ${intent.getStringExtra(EXTRA_ACK)}: result=$result http=${intent.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0)}",
                    )
                    ACTION_DOWNLOADED -> intent.data?.let { uri ->
                        sms.downloaded(
                            uri, file, intent.getIntExtra(EXTRA_SUB_ID, -1), intent.getStringExtra(EXTRA_TRANSACTION_ID),
                            intent.getStringExtra(EXTRA_LOCATION), intent.getIntExtra(EXTRA_ATTEMPT, 0), result == Activity.RESULT_OK,
                        )
                    }
                }
            } finally {
                file?.delete()
            }
        }
    }

    companion object {
        const val ACTION_SENT = "app.transmit.sms.MMS_SENT"
        const val ACTION_DOWNLOADED = "app.transmit.sms.MMS_DOWNLOADED"
        const val ACTION_ACK_SENT = "app.transmit.sms.MMS_ACK_SENT"
        const val EXTRA_FILE = "file"
        const val EXTRA_SUB_ID = "sub_id"
        const val EXTRA_TRANSACTION_ID = "tr_id"
        const val EXTRA_LOCATION = "location"
        const val EXTRA_ATTEMPT = "attempt"
        const val EXTRA_THREAD = "thread"
        const val EXTRA_ACK = "ack"
    }
}

/** "Respond via message" from the incoming-call screen: the dialer's quick replies, sent as SMS without a screen. */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val recipients = intent?.data?.let { MainActivity.recipientsOf(it) }.orEmpty()
        if (text.isNullOrBlank() || recipients.isEmpty() || !SmsRole.heldByAndroid(this)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val container = app.container
        container.scope.launch {
            runCatching { container.sms.sender.sendTo(recipients, text) }.onFailure { Log.w("RespondViaMessage", "Not sent", it) }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}
