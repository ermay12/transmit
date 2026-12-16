package app.transmit.access

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.transmit.app
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Background work for AI access: purchase delivery, the daily refresh, and telling existing users about the free plan. */
object AccessWork {
    private const val DELIVERY = "purchase-delivery"
    private const val REFRESH = "access-refresh"
    private const val FREE_NEWS = "free-news"
    /** Versions before 1.2.0: "Your free week ends tomorrow". */
    private const val OLD_REMINDER = "trial-reminder"

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Sends queued purchase tokens once a network is up, backing off while the Worker or Google is failing. */
    fun scheduleDelivery(context: Context) {
        val request = OneTimeWorkRequestBuilder<PurchaseDeliveryWorker>()
            .setConstraints(online)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(DELIVERY, ExistingWorkPolicy.KEEP, request)
    }

    /** Once a day: renewals, upgrades, lapses and refunds, and OpenRouter's view of the allowance. */
    fun scheduleDailyRefresh(context: Context) {
        val request = PeriodicWorkRequestBuilder<AccessRefreshWorker>(1, TimeUnit.DAYS)
            .setConstraints(online)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(REFRESH, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * [FreeNewsWorker], for an install from before the free plan: now, or after [delay]. [again] is for the worker
     * itself, to run once more later.
     */
    fun scheduleFreeNews(context: Context, delay: Duration = Duration.ZERO, again: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<FreeNewsWorker>()
            .setConstraints(online)
            .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()
        val policy = if (again) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(FREE_NEWS, policy, request)
    }

    /** A free week that was running had a reminder set for its sixth day. */
    fun cancelOldReminder(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(OLD_REMINDER)
    }
}

class PurchaseDeliveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val purchases = applicationContext.app.container.purchases
        purchases.deliver()
        return if (purchases.hasQueued()) Result.retry() else Result.success()
    }
}

class AccessRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.app.container
        c.purchases.sync()
        c.access.refresh(force = true)
        c.access.reconcile()
        return Result.success()
    }
}

/** Whether and when to tell an existing user that Transmit is free now. */
enum class FreeNews {
    POST,

    /** It's night: post in the morning. */
    MORNING,

    /** The free plan's key isn't here yet, so for them it wouldn't be true yet: try again later. */
    LATER,

    /** Nothing to tell them. */
    SKIP,
    ;

    companion object {
        private val FROM: LocalTime = LocalTime.of(9, 0)
        private val UNTIL: LocalTime = LocalTime.of(20, 0)

        /**
         * [before] is the mode before the free plan's key was asked for, and [after] the one since. Subscribers and
         * people on their own key aren't told (owner, 2026-12-16), nor is anyone whose copy or device can't have the
         * free plan. Someone who never turned translation on is: for them it's the reason to.
         */
        fun decide(before: AiAccess, after: AiAccess, keyPending: Boolean, fromPlay: Boolean, canPost: Boolean, at: LocalTime): FreeNews = when {
            !fromPlay || !canPost -> SKIP
            after is AiAccess.Subscribed || after == AiAccess.Byok || after == AiAccess.Ended -> SKIP
            after == AiAccess.None && before == AiAccess.Free -> SKIP
            after == AiAccess.Free && keyPending -> LATER
            at < FROM || at >= UNTIL -> MORNING
            else -> POST
        }

        /** From [now] until the next time it may be posted. */
        fun untilMorning(now: ZonedDateTime): Duration {
            val today = now.with(FROM)
            return Duration.between(now, if (today > now) today else now.plusDays(1).with(FROM))
        }
    }
}

/**
 * Once per install from before the free plan (1.2.0), after the update: gets the free plan's key for someone whose free
 * week or subscription had ended or was running, then posts "Transmit is now free for everyone", in the daytime.
 */
class FreeNewsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.app.container
        val access = c.access
        if (!access.freeNewsDue()) return Result.success()
        val before = access.current()
        val after = access.ready()
        when (FreeNews.decide(before, after, access.freeKeyPending(), c.purchases.available, c.notifier.canPost(), LocalTime.now())) {
            FreeNews.LATER -> return Result.retry()
            FreeNews.MORNING -> {
                AccessWork.scheduleFreeNews(applicationContext, FreeNews.untilMorning(ZonedDateTime.now()), again = true)
                return Result.success()
            }
            FreeNews.POST -> c.notifier.notifyFreeNews()
            FreeNews.SKIP -> Unit
        }
        access.freeNewsDone()
        return Result.success()
    }
}
