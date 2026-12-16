package app.transmit.access

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The allowance as last read from the backend or OpenRouter: [remainingUsd] of [allowanceUsd] were left, counting
 * spending up to [at]; managed calls the app logged since then are subtracted on top. [remainingUsd] is the key's limit
 * minus what was spent, and [limitAt] is since when that limit is known to stand: a Worker answer that raised or set it
 * sees it as it is, while OpenRouter's figures, the limit included, can be minutes old.
 */
data class AllowanceBaseline(val allowanceUsd: Double, val remainingUsd: Double, val at: Long, val limitAt: Long = at) {
    fun usedFraction(spentSince: Double): Double =
        if (allowanceUsd <= 0) 1.0 else ((allowanceUsd - remainingUsd + spentSince) / allowanceUsd).coerceIn(0.0, 1.0)

    /**
     * Whether [newer] (a reading of the same allowance) may replace this one: only if it saw neither the limit nor the
     * spending earlier than this one did. An older figure never overwrites a newer one, so the percent doesn't go back
     * in time when a stale reading arrives after the Worker's answer.
     */
    fun yieldsTo(newer: AllowanceBaseline): Boolean = newer.limitAt >= limitAt && newer.at >= at
}

/** What's saved about AI access. The managed key and purchase token live in the encrypted [app.transmit.data.SecretStore]. */
data class StoredAccess(
    /** The user chose their own key. Kept apart from [entitlement], so switching back and forth loses neither. */
    val ownKey: Boolean = false,
    val entitlement: Entitlement? = null,
    /** A subscription ended and the free plan can't run on this device: only then is there nothing in [entitlement]. */
    val ended: Boolean = false,
    val keyHash: String? = null,
    val baseline: AllowanceBaseline? = null,
    /** [AiAccess.kind] when last seen, to notice that a subscription ended while the app was closed. */
    val lastKind: String? = null,
    /** The [allowancePeriod] the Home "nearly used up" banner was dismissed for. */
    val warningDismissedFor: String? = null,
    /** The Worker answered `key_mismatch`: another device holds the subscription's key. Only the Worker sets this. */
    val inUseElsewhere: Boolean = false,
    /** The chats' "Translation is off" strip was dismissed; it stays hidden in every chat from then on. */
    val offStripDismissed: Boolean = false,
    /** Home's "Translation is off" banner was dismissed; it stays hidden from then on. Settings keeps its plan card. */
    val offBannerDismissed: Boolean = false,
    /**
     * The [allowancePeriod] whose run to 100% has had its one Worker check (in case it renewed) and is still used up.
     * Cleared once the allowance is below 100% again, so the next crossing gets its own check.
     */
    val limitCheckedFor: String? = null,
    /** The [allowancePeriod] the "You've used this month's AI" dialog was shown for: once per period. */
    val usedUpPromptedFor: String? = null,
    /** The [allowancePeriod] the free plan's "You've used this week's translations" banner was dismissed for. */
    val usedUpDismissedFor: String? = null,
    /**
     * This install is from before the free plan (1.2.0), and its user hasn't been told yet that Transmit is free now
     * ([FreeNewsWorker] tells them once).
     */
    val freeNews: Boolean = false,
) {
    fun resolve(now: Long): AiAccess {
        if (ownKey) return AiAccess.Byok
        return when (val e = entitlement) {
            null -> if (ended) AiAccess.Ended else AiAccess.None
            // Free even while its key is on the way: nothing asks the user to turn translation on meanwhile.
            is Entitlement.Free -> AiAccess.Free
            // A subscription that's over goes on as the free plan (see [freeKeyDue]), without a word.
            is Entitlement.Subscription -> if (e.lapsed(now)) {
                AiAccess.Free
            } else {
                // A switch only happens at a renewal, so one is never shown for a plan that won't renew.
                AiAccess.Subscribed(
                    e.tier, e.periodEndsAt.takeIf { e.autoRenewing }, inUseElsewhere,
                    pendingSwitch = e.pendingSwitch.takeIf { e.autoRenewing }, periodEndsAt = e.periodEndsAt,
                    canceled = !e.autoRenewing,
                )
            }
        }
    }

    /**
     * Names the allowance period now: the free plan's week, or a plan's billing period. A new week, a renewal or an
     * upgrade is a new period, so a dismissed banner shows again then.
     */
    fun allowancePeriod(now: Long): String? = when (val e = entitlement) {
        null -> null
        is Entitlement.Free -> "free:${FreeWeek.start(now)}"
        is Entitlement.Subscription -> "sub:${e.tier.name}:${e.periodEndsAt ?: 0}"
    }

    /**
     * The allowance to count from now. The free plan's starts over with each week: a figure from an earlier week stands
     * for a full allowance since Monday. Null while the free plan's key is still to come, since the stored figure is
     * another key's.
     */
    fun allowanceBaseline(now: Long): AllowanceBaseline? = when (val e = entitlement) {
        null -> null
        is Entitlement.Subscription -> baseline.takeUnless { e.lapsed(now) }
        is Entitlement.Free -> {
            val week = FreeWeek.start(now)
            baseline.takeUnless { e.keyPending }?.let { b -> if (b.at < week) AllowanceBaseline(b.allowanceUsd, b.allowanceUsd, week) else b }
        }
    }

    fun warningDismissed(now: Long): Boolean = warningDismissedFor != null && warningDismissedFor == allowancePeriod(now)

    fun usedUpDismissed(now: Long): Boolean = usedUpDismissedFor != null && usedUpDismissedFor == allowancePeriod(now)

    /** The free plan or a subscription, whichever mode the user picked. */
    fun hasManaged(now: Long) = copy(ownKey = false).resolve(now).isManaged

    /**
     * The free plan's key is still to come: after an update from a free week, when a subscription is over, or when its
     * own key was refused. Not while the user is on their own key.
     */
    fun freeKeyDue(now: Long): Boolean = !ownKey && when (val e = entitlement) {
        null -> false
        is Entitlement.Free -> e.keyPending
        is Entitlement.Subscription -> e.lapsed(now)
    }
}

class AccessStore(private val store: DataStore<Preferences>, private val hasOwnKey: () -> Boolean) {
    val state: Flow<StoredAccess> = store.data.map { decode(it, hasOwnKey) }

    suspend fun current(): StoredAccess = state.first()

    suspend fun update(block: (StoredAccess) -> StoredAccess) {
        store.edit { p -> encode(block(decode(p, hasOwnKey)), p) }
    }

    /**
     * Saves what [decode] makes of an older version's data: the mode an install from before access modes starts in, so
     * it no longer depends on the saved keys, and a free week as the free plan.
     */
    suspend fun migrate() {
        store.edit { p -> if (p[K.version] != VERSION) encode(decode(p, hasOwnKey), p) }
    }

    private object K {
        val version = intPreferencesKey("version")
        val ownKey = booleanPreferencesKey("own_key")
        val entitlement = stringPreferencesKey("entitlement")
        val freeKeyPending = booleanPreferencesKey("free_key_pending")
        val freeAfterSubscription = booleanPreferencesKey("free_after_subscription")
        /** Version 1 only: when the free week ended. */
        val trialEndsAt = longPreferencesKey("trial_ends_at")
        val tier = stringPreferencesKey("sub_tier")
        val periodEndsAt = longPreferencesKey("sub_period_ends_at")
        val autoRenewing = booleanPreferencesKey("sub_auto_renewing")
        val pendingTier = stringPreferencesKey("sub_pending_tier")
        val pendingStartsAt = longPreferencesKey("sub_pending_starts_at")
        /** Version 1 only: why the free week or subscription ended. */
        val endedV1 = stringPreferencesKey("ended")
        val ended = booleanPreferencesKey("sub_ended")
        val keyHash = stringPreferencesKey("key_hash")
        val allowanceUsd = doublePreferencesKey("allowance_usd")
        val remainingUsd = doublePreferencesKey("allowance_remaining_usd")
        val baselineAt = longPreferencesKey("allowance_at")
        val limitAt = longPreferencesKey("allowance_limit_at")
        val lastKind = stringPreferencesKey("last_kind")
        val warningDismissedFor = stringPreferencesKey("warning_dismissed_for")
        val inUseElsewhere = booleanPreferencesKey("in_use_elsewhere")
        val offStripDismissed = booleanPreferencesKey("off_strip_dismissed")
        val offBannerDismissed = booleanPreferencesKey("off_banner_dismissed")
        val limitCheckedFor = stringPreferencesKey("limit_checked_for")
        val usedUpPromptedFor = stringPreferencesKey("used_up_prompted_for")
        /** Version 1 only: Home's free-week notices. */
        val freeWeekNoticeDismissedFor = stringPreferencesKey("free_week_notice_dismissed_for")
        val usedUpDismissedFor = stringPreferencesKey("used_up_dismissed_for")
        val freeNews = booleanPreferencesKey("free_news")
    }

    companion object {
        /** 2 since the free plan (1.2.0). */
        private const val VERSION = 2

        /**
         * Before access modes (0.3 and earlier) the only AI was the user's own key: an install with a key saved starts
         * in BYOK, one without in NONE. Version 1, before the free plan, is [fromVersion1].
         */
        fun decode(p: Preferences, hasOwnKey: () -> Boolean): StoredAccess = when (p[K.version]) {
            null -> StoredAccess(ownKey = hasOwnKey())
            1 -> fromVersion1(p, read(p))
            else -> read(p)
        }

        /**
         * An install from before the free plan. A free week, running or over, and a subscription that had ended go on as
         * the free plan, whose key is still to come. With translation never turned on it stays off, since turning it on
         * sends messages to the AI provider; "Translation is off" shows once more, now that it's free. Either way the
         * user hears about it ([StoredAccess.freeNews]).
         */
        private fun fromVersion1(p: Preferences, s: StoredAccess): StoredAccess {
            val ended = p[K.endedV1]
            val free = ended != null || p[K.entitlement] == "trial"
            return s.copy(
                entitlement = if (free) Entitlement.Free(keyPending = true, afterSubscription = ended == "SUBSCRIPTION_ENDED") else s.entitlement,
                keyHash = s.keyHash.takeUnless { free },
                baseline = s.baseline.takeUnless { free },
                offStripDismissed = false,
                offBannerDismissed = false,
                freeNews = true,
            )
        }

        private fun read(p: Preferences): StoredAccess {
            val entitlement = when (p[K.entitlement]) {
                "free" -> Entitlement.Free(p[K.freeKeyPending] ?: false, p[K.freeAfterSubscription] ?: false)
                "subscription" -> Tier.entries.firstOrNull { it.name == p[K.tier] }?.let { tier ->
                    val pending = Tier.entries.firstOrNull { it.name == p[K.pendingTier] }?.let { t -> p[K.pendingStartsAt]?.let { PlanSwitch(t, it) } }
                    Entitlement.Subscription(tier, p[K.periodEndsAt]?.takeIf { it > 0 }, p[K.autoRenewing] ?: true, pending)
                }
                else -> null
            }
            val baseline = p[K.allowanceUsd]?.let { usd ->
                val at = p[K.baselineAt] ?: 0
                AllowanceBaseline(usd, p[K.remainingUsd] ?: usd, at, p[K.limitAt] ?: at)
            }
            return StoredAccess(
                ownKey = p[K.ownKey] ?: false,
                entitlement = entitlement,
                ended = p[K.ended] ?: false,
                keyHash = p[K.keyHash],
                baseline = baseline,
                lastKind = p[K.lastKind],
                warningDismissedFor = p[K.warningDismissedFor],
                inUseElsewhere = p[K.inUseElsewhere] ?: false,
                offStripDismissed = p[K.offStripDismissed] ?: false,
                offBannerDismissed = p[K.offBannerDismissed] ?: false,
                limitCheckedFor = p[K.limitCheckedFor],
                usedUpPromptedFor = p[K.usedUpPromptedFor],
                usedUpDismissedFor = p[K.usedUpDismissedFor],
                freeNews = p[K.freeNews] ?: false,
            )
        }

        fun encode(s: StoredAccess, p: MutablePreferences) {
            p[K.version] = VERSION
            p[K.ownKey] = s.ownKey
            listOf(K.trialEndsAt, K.periodEndsAt).forEach { p.remove(it) }
            listOf(K.endedV1, K.freeWeekNoticeDismissedFor, K.tier).forEach { p.remove(it) }
            listOf(K.freeKeyPending, K.freeAfterSubscription).forEach { p.remove(it) }
            p.remove(K.autoRenewing)
            p.remove(K.pendingTier)
            p.remove(K.pendingStartsAt)
            when (val e = s.entitlement) {
                null -> p.remove(K.entitlement)
                is Entitlement.Free -> {
                    p[K.entitlement] = "free"
                    if (e.keyPending) p[K.freeKeyPending] = true
                    if (e.afterSubscription) p[K.freeAfterSubscription] = true
                }
                is Entitlement.Subscription -> {
                    p[K.entitlement] = "subscription"
                    p[K.tier] = e.tier.name
                    e.periodEndsAt?.let { p[K.periodEndsAt] = it }
                    p[K.autoRenewing] = e.autoRenewing
                    e.pendingSwitch?.let {
                        p[K.pendingTier] = it.tier.name
                        p[K.pendingStartsAt] = it.startsAt
                    }
                }
            }
            if (s.ended) p[K.ended] = true else p.remove(K.ended)
            if (s.keyHash != null) p[K.keyHash] = s.keyHash else p.remove(K.keyHash)
            val b = s.baseline
            if (b != null) {
                p[K.allowanceUsd] = b.allowanceUsd
                p[K.remainingUsd] = b.remainingUsd
                p[K.baselineAt] = b.at
                p[K.limitAt] = b.limitAt
            } else {
                listOf(K.allowanceUsd, K.remainingUsd).forEach { p.remove(it) }
                listOf(K.baselineAt, K.limitAt).forEach { p.remove(it) }
            }
            if (s.lastKind != null) p[K.lastKind] = s.lastKind else p.remove(K.lastKind)
            if (s.warningDismissedFor != null) p[K.warningDismissedFor] = s.warningDismissedFor else p.remove(K.warningDismissedFor)
            if (s.inUseElsewhere) p[K.inUseElsewhere] = true else p.remove(K.inUseElsewhere)
            if (s.offStripDismissed) p[K.offStripDismissed] = true else p.remove(K.offStripDismissed)
            if (s.offBannerDismissed) p[K.offBannerDismissed] = true else p.remove(K.offBannerDismissed)
            if (s.limitCheckedFor != null) p[K.limitCheckedFor] = s.limitCheckedFor else p.remove(K.limitCheckedFor)
            if (s.usedUpPromptedFor != null) p[K.usedUpPromptedFor] = s.usedUpPromptedFor else p.remove(K.usedUpPromptedFor)
            if (s.usedUpDismissedFor != null) p[K.usedUpDismissedFor] = s.usedUpDismissedFor else p.remove(K.usedUpDismissedFor)
            if (s.freeNews) p[K.freeNews] = true else p.remove(K.freeNews)
        }
    }
}
