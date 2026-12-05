package app.transmit.sms

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.transmit.app
import app.transmit.messaging.Message
import app.transmit.messaging.TransportException
import app.transmit.sms.pdu.PduComposer
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * MMS downloads through Android's MMS service ([android.telephony.SmsManager.downloadMultimediaMessage]), which uses the
 * carrier's MMSC settings. The file it writes is handed back to [MmsStatusReceiver], and [SmsIncoming.onMmsDownloaded]
 * stores the message. A failed download is tried again a few times ([MmsDownloadWorker]); the user can tap it too.
 */
internal class MmsDownloads(private val context: Context, private val sims: SimCards) {
    /** Notification rows being downloaded now, so a tap during the automatic download doesn't start another. */
    private val inFlight: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Starts downloading notification row [id]. False when it's already under way or couldn't start. */
    fun start(id: Long, contentLocation: String, transactionId: String?, subId: Int, attempt: Int = 0): Boolean {
        if (!inFlight.add(id)) return false
        val notificationUri = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id)
        return try {
            val file = PduFiles.create(context, "dl-$id")
            val contentUri = PduFiles.uri(context, file)
            PduFiles.grantToMmsService(context, contentUri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val intent = Intent(context, MmsStatusReceiver::class.java)
                .setAction(MmsStatusReceiver.ACTION_DOWNLOADED)
                .setData(notificationUri)
                .putExtra(MmsStatusReceiver.EXTRA_FILE, file.absolutePath)
                .putExtra(MmsStatusReceiver.EXTRA_SUB_ID, subId)
                .putExtra(MmsStatusReceiver.EXTRA_TRANSACTION_ID, transactionId)
                .putExtra(MmsStatusReceiver.EXTRA_LOCATION, contentLocation)
                .putExtra(MmsStatusReceiver.EXTRA_ATTEMPT, attempt)
            val pi = PendingIntent.getBroadcast(context, PduFiles.nextRequestCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            sims.smsManager(subId).downloadMultimediaMessage(context, contentLocation, contentUri, null, pi)
            true
        } catch (e: Exception) {
            Log.e(TAG, "MMS download request failed", e)
            inFlight.remove(id)
            false
        }
    }

    /** The download of row [id] ended, one way or the other. */
    fun finished(id: Long) {
        inFlight.remove(id)
    }

    /** The user asked for [m], an MMS not downloaded yet. */
    fun download(m: Message, row: SmsMapping.MmsRow?) {
        if (row == null || !row.pending) return
        val location = row.contentLocation ?: throw TransportException("This message can't be downloaded")
        if (row.expiry > 0 && row.expiry * 1000 < System.currentTimeMillis()) {
            throw TransportException("This message expired before it could be downloaded")
        }
        start(row.id, location, null, row.subId.takeIf { it >= 0 } ?: m.subId)
    }

    /** Tells the MMSC the message for [transactionId] arrived, so it stops announcing it. */
    fun acknowledge(notificationTransactionId: String?, retrieveTransactionId: String?, subId: Int) {
        notificationTransactionId?.let { send(PduComposer.notifyResponse(it), "notifyresp", subId) }
        retrieveTransactionId?.let { send(PduComposer.acknowledge(it), "ack", subId) }
    }

    private fun send(pdu: ByteArray, name: String, subId: Int) {
        try {
            val file = PduFiles.create(context, name)
            file.writeBytes(pdu)
            val contentUri = PduFiles.uri(context, file)
            PduFiles.grantToMmsService(context, contentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val intent = Intent(context, MmsStatusReceiver::class.java)
                .setAction(MmsStatusReceiver.ACTION_ACK_SENT)
                .putExtra(MmsStatusReceiver.EXTRA_FILE, file.absolutePath)
            val pi = PendingIntent.getBroadcast(context, PduFiles.nextRequestCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            sims.smsManager(subId).sendMultimediaMessage(context, contentUri, null, null, pi)
        } catch (e: Exception) {
            Log.w(TAG, "MMS acknowledgement failed", e)
        }
    }

    companion object {
        private const val TAG = "MmsDownloads"
        /** Automatic tries after the first: half a minute, two minutes, ten minutes later. */
        val RETRY_DELAYS_S = listOf(30L, 120L, 600L)

        /** Downloads row [id] again after a wait, when the phone is online, unless that was the last try. */
        fun scheduleRetry(context: Context, id: Long, attempt: Int) {
            val delay = RETRY_DELAYS_S.getOrNull(attempt) ?: return
            val request = OneTimeWorkRequestBuilder<MmsDownloadWorker>()
                .setInitialDelay(delay, TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(MmsDownloadWorker.KEY_ID to id, MmsDownloadWorker.KEY_ATTEMPT to attempt + 1))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("mms-download-$id", ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Tries a failed MMS download again ([MmsDownloads.scheduleRetry]), if Transmit is still the SMS app and it's still due. */
class MmsDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, -1)
        if (id < 0) return Result.success()
        applicationContext.app.container.sms.retryDownload(id, inputData.getInt(KEY_ATTEMPT, 1))
        return Result.success()
    }

    companion object {
        const val KEY_ID = "id"
        const val KEY_ATTEMPT = "attempt"
    }
}

/** The PDU files Android's MMS service reads (sending) and writes (downloading), shared through Transmit's FileProvider. */
internal object PduFiles {
    private val requestCodes = AtomicInteger((System.currentTimeMillis() % 100_000).toInt())

    fun nextRequestCode() = requestCodes.incrementAndGet()

    fun create(context: Context, name: String): File =
        File(File(context.cacheDir, DIR).apply { mkdirs() }, "$name-${System.nanoTime()}.pdu").apply { createNewFile() }

    fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    /** Android's MMS service runs in one of these packages, depending on the phone's maker. */
    fun grantToMmsService(context: Context, uri: Uri, flags: Int) {
        listOf("com.android.phone", "com.android.mms.service").forEach { pkg ->
            runCatching { context.grantUriPermission(pkg, uri, flags) }
        }
    }

    /** Clears PDU files left over from a process that ended mid-send, a day on. */
    fun sweep(context: Context) {
        val cutoff = System.currentTimeMillis() - 24 * 3600_000L
        File(context.cacheDir, DIR).listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    private const val DIR = "mms"
}
