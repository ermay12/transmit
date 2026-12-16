package app.transmit.access

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityException
import com.google.android.play.core.integrity.StandardIntegrityManager.PrepareIntegrityTokenRequest
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenProvider
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenRequest
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Proof for `/v1/free` that this is the Play copy of Transmit on a genuine device. */
interface DeviceAttestation {
    /** Gets ready ahead of time (onboarding, the plans screen), so turning translation on is quicker. */
    fun warm() {}

    /** A fresh token bound to [requestHash]. Throws [AttestationException] when none can be had. */
    suspend fun token(requestHash: String): String

    companion object {
        /** `backend/API.md`: lowercase hex SHA-256 of "transmit-trial-v1:" + ANDROID_ID (named for the free week it began with). */
        fun requestHash(androidId: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest("transmit-trial-v1:$androidId".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}

class AttestationException(val error: AccessError, cause: Throwable? = null) : Exception(error.detail, cause)

/**
 * Play Integrity's standard request. The token provider is prepared lazily (or by [warm]) and kept; one that fails is
 * prepared again, after a wait where Google says the trouble is temporary ([retryWait]). The token itself is requested right before `/v1/free`, since the Worker rejects
 * tokens older than 10 minutes.
 */
class PlayIntegrity(
    context: Context,
    private val scope: CoroutineScope,
    private val cloudProjectNumber: Long = CLOUD_PROJECT_NUMBER,
) : DeviceAttestation {
    private val appContext = context.applicationContext
    private val manager by lazy { IntegrityManagerFactory.createStandard(appContext) }
    private var prepared: Deferred<StandardIntegrityTokenProvider>? = null

    override fun warm() {
        provider(fresh = false)
    }

    private fun provider(fresh: Boolean): Deferred<StandardIntegrityTokenProvider> = synchronized(this) {
        val current = prepared
        val failed = current != null && current.isCompleted && current.getCompletionExceptionOrNull() != null
        if (!fresh && current != null && !failed) return current
        scope.async {
            manager.prepareIntegrityToken(PrepareIntegrityTokenRequest.builder().setCloudProjectNumber(cloudProjectNumber).build()).await()
        }.also { prepared = it }
    }

    override suspend fun token(requestHash: String): String {
        val request = StandardIntegrityTokenRequest.builder().setRequestHash(requestHash).build()
        return retrying({ (it as? StandardIntegrityException)?.errorCode }) { fresh ->
            provider(fresh).await().request(request).await().token()
        }
    }

    companion object {
        private const val TAG = "Integrity"
        /** Google Cloud project `transmit-515111`. */
        const val CLOUD_PROJECT_NUMBER = 36162671718L

        /** Google's temporary errors: its guide says to wait a little longer before each new try. */
        private val TEMPORARY = setOf(
            StandardIntegrityErrorCode.TOO_MANY_REQUESTS,
            StandardIntegrityErrorCode.CANNOT_BIND_TO_SERVICE,
            StandardIntegrityErrorCode.GOOGLE_SERVER_UNAVAILABLE,
            StandardIntegrityErrorCode.CLIENT_TRANSIENT_ERROR,
            StandardIntegrityErrorCode.INTERNAL_ERROR,
        )
        private val WAITS_MS = listOf(1_000L, 3_000L)

        /**
         * How long to wait before trying again after the [failures]th failure, or null to give up. An error that isn't
         * temporary gets one more try at once, since the provider may just have expired. The user is watching a spinner,
         * so this stays at seconds.
         */
        internal fun retryWait(failures: Int, code: Int?): Long? = when {
            code in TEMPORARY -> WAITS_MS.getOrNull(failures - 1)
            failures == 1 -> 0
            else -> null
        }

        /** Runs [attempt] until it succeeds or [retryWait] gives up; from the second try on with a fresh provider. */
        internal suspend fun <T> retrying(
            codeOf: (Exception) -> Int?,
            pause: suspend (Long) -> Unit = { delay(it) },
            attempt: suspend (fresh: Boolean) -> T,
        ): T {
            var failures = 0
            while (true) {
                try {
                    return attempt(failures > 0)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val code = codeOf(e)
                    val wait = retryWait(++failures, code)
                    Log.w(TAG, "Integrity token failed ($failures, code $code)" + if (wait != null) ", trying again" else "", e)
                    if (wait == null) throw AttestationException(errorFor(code), e)
                    pause(wait)
                }
            }
        }

        /** No Play Store or Play services means the free plan can't run on this device; a network blip is just that. */
        fun errorFor(code: Int?): AccessError {
            val mapped = when (code) {
                StandardIntegrityErrorCode.NETWORK_ERROR -> AccessErrorCode.NETWORK
                StandardIntegrityErrorCode.PLAY_STORE_NOT_FOUND,
                StandardIntegrityErrorCode.PLAY_SERVICES_NOT_FOUND,
                StandardIntegrityErrorCode.API_NOT_AVAILABLE,
                StandardIntegrityErrorCode.APP_NOT_INSTALLED -> AccessErrorCode.DEVICE_NOT_SUPPORTED
                else -> AccessErrorCode.SERVICE
            }
            val cause = "play_integrity_${code ?: "unknown"}"
            return AccessError(mapped, detail = cause, retryable = mapped == AccessErrorCode.NETWORK, cause = cause)
        }
    }
}

/** Waits for a Play services [Task]. */
suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { t ->
        val e = t.exception
        when {
            e != null -> cont.resumeWithException(e)
            t.isCanceled -> cont.cancel()
            else -> cont.resume(t.result)
        }
    }
}
