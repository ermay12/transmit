package app.transmit.access

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.transmit.ai.Effort
import app.transmit.ai.ProviderType
import app.transmit.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The access modes, how they resolve over time, how they're stored, and the migration from 0.3. */
class AccessModelTest {
    private val now = 1_000_000_000L
    private val day = 86_400_000L

    @Test
    fun upgradeWithASavedKeyIsByokAndWithoutOneIsNone() {
        val legacy = preferencesOf()
        assertEquals(AiAccess.Byok, AccessStore.decode(legacy) { true }.resolve(now))
        assertEquals(AiAccess.None, AccessStore.decode(legacy) { false }.resolve(now))
    }

    @Test
    fun migratedModeNoLongerDependsOnTheSavedKeys() {
        val p = mutablePreferencesOf()
        AccessStore.encode(AccessStore.decode(p) { true }, p)
        // The key is removed later: still BYOK, with the key missing, rather than silently switching mode.
        assertEquals(AiAccess.Byok, AccessStore.decode(p) { false }.resolve(now))
    }

    @Test
    fun everyStateSurvivesStoring() {
        val states = listOf(
            StoredAccess(),
            StoredAccess(entitlement = Entitlement.Free(), keyHash = "h1", baseline = AllowanceBaseline(0.5, 0.2, now)),
            // The Worker's answer: spending as OpenRouter booked it a few minutes ago, the limit as it is now.
            StoredAccess(entitlement = Entitlement.Subscription(Tier.STANDARD, now + day), baseline = AllowanceBaseline(4.5, 4.4, now - 180_000, limitAt = now)),
            StoredAccess(entitlement = Entitlement.Subscription(Tier.PLUS, now + 30 * day, autoRenewing = false), lastKind = "SUBSCRIBED"),
            StoredAccess(ended = true),
            StoredAccess(ownKey = true, entitlement = Entitlement.Free(keyPending = true, afterSubscription = true)),
            StoredAccess(offStripDismissed = true, warningDismissedFor = "sub:1", inUseElsewhere = true),
            StoredAccess(entitlement = Entitlement.Free(keyPending = true), usedUpDismissedFor = "free:1", freeNews = true),
            StoredAccess(entitlement = Entitlement.Subscription(Tier.PLUS, now + 9 * day, pendingSwitch = PlanSwitch(Tier.STANDARD, now + 9 * day)), keyHash = "h2"),
        )
        for (s in states) {
            val p = mutablePreferencesOf()
            AccessStore.encode(s, p)
            assertEquals(s, AccessStore.decode(p) { error("migrated installs don't look at keys") })
        }
        // Clearing fields removes them.
        val p = mutablePreferencesOf()
        AccessStore.encode(states[1], p)
        AccessStore.encode(StoredAccess(), p)
        assertEquals(StoredAccess(), AccessStore.decode(p) { false })
        // A switch that's gone from the Worker's answer (renewal turned off, say) is gone once that answer is stored.
        AccessStore.encode(states.last(), p)
        val kept = StoredAccess(entitlement = Entitlement.Subscription(Tier.PLUS, now + 9 * day), keyHash = "h2")
        AccessStore.encode(kept, p)
        assertEquals(kept, AccessStore.decode(p) { false })
    }

    /** A figure stored before limits carried their own time saw its limit when it saw the spending. */
    @Test
    fun anOlderFigureNeverOverwritesANewerOne() {
        val p = mutablePreferencesOf()
        AccessStore.encode(StoredAccess(baseline = AllowanceBaseline(4.5, 1.0, now)), p)
        p.remove(androidx.datastore.preferences.core.longPreferencesKey("allowance_limit_at"))
        assertEquals(AllowanceBaseline(4.5, 1.0, now, limitAt = now), AccessStore.decode(p) { false }.baseline)

        val worker = AllowanceBaseline(4.5, 4.5, at = now, limitAt = now)
        // OpenRouter's /key a moment later, still showing the limit from before the renewal (beta6: 85% after it).
        assertFalse(worker.yieldsTo(AllowanceBaseline(4.5, 0.675, at = now + 17_000 - 180_000, limitAt = now + 17_000 - 180_000)))
        // Once its figures are newer than the Worker's, in limit and in spending, OpenRouter's reading counts.
        assertTrue(worker.yieldsTo(AllowanceBaseline(4.5, 0.0001, at = now + 1, limitAt = now + 1)))
        // Seeing a newer limit isn't enough if the spending it counts is older.
        assertFalse(worker.yieldsTo(AllowanceBaseline(4.5, 3.0, at = now - 1, limitAt = now + 1)))
    }

    // ---- updating from before the free plan (version 1 of the store, up to 1.1.1) -------------------------------

    private fun v1(entitlement: String? = null, ended: String? = null, ownKey: Boolean = false, more: androidx.datastore.preferences.core.MutablePreferences.() -> Unit = {}) =
        mutablePreferencesOf(intPreferencesKey("version") to 1, booleanPreferencesKey("own_key") to ownKey).apply {
            entitlement?.let { this[stringPreferencesKey("entitlement")] = it }
            ended?.let { this[stringPreferencesKey("ended")] = it }
            more()
        }

    /** Read, then stored and read again, as the app does on its first run after the update. */
    private fun migrated(p: androidx.datastore.preferences.core.MutablePreferences): StoredAccess {
        val s = AccessStore.decode(p) { error("migrated installs don't look at keys") }
        AccessStore.encode(s, p)
        assertEquals(s, AccessStore.decode(p) { false })
        assertEquals(2, p[intPreferencesKey("version")])
        return s
    }

    /** Running, past its end, or used up: the free week becomes the free plan, whose key is still to come. */
    @Test
    fun anyFreeWeekBecomesTheFreePlan() {
        fun trial(endsAt: Long, ended: String? = null) = migrated(
            v1("trial", ended) {
                this[longPreferencesKey("trial_ends_at")] = endsAt
                this[stringPreferencesKey("key_hash")] = "old"
                this[doublePreferencesKey("allowance_usd")] = 0.5
                this[doublePreferencesKey("allowance_remaining_usd")] = 0.0
                this[longPreferencesKey("allowance_at")] = now
                this[stringPreferencesKey("free_week_notice_dismissed_for")] = "trial:$endsAt|last"
            },
        )
        for (s in listOf(trial(now + 3 * day), trial(now - 20 * day), trial(now + day, "TRIAL_USED_UP"), trial(now - day, "TRIAL_EXPIRED"))) {
            assertEquals(Entitlement.Free(keyPending = true), s.entitlement)
            assertEquals(AiAccess.Free, s.resolve(now))
            assertTrue(s.freeKeyDue(now))
            // The old key's figures say nothing about the new allowance.
            assertNull(s.allowanceBaseline(now))
            assertNull(s.keyHash)
            assertTrue(s.freeNews)
        }
    }

    @Test
    fun anEndedSubscriptionBecomesTheFreePlanAndAnActiveOneStays() {
        fun sub(ended: String?) = migrated(
            v1("subscription", ended) {
                this[stringPreferencesKey("sub_tier")] = "PLUS"
                this[longPreferencesKey("sub_period_ends_at")] = now + day
                this[doublePreferencesKey("allowance_usd")] = 9.0
            },
        )
        val over = sub("SUBSCRIPTION_ENDED")
        assertEquals(Entitlement.Free(keyPending = true, afterSubscription = true), over.entitlement)
        val active = sub(null)
        assertEquals(AiAccess.Subscribed(Tier.PLUS, now + day), active.resolve(now))
        assertEquals(9.0, active.baseline!!.allowanceUsd, 0.0)
        assertFalse(active.freeKeyDue(now))
        // A restore that found a lapsed subscription, with nothing else on the device.
        assertEquals(Entitlement.Free(keyPending = true, afterSubscription = true), migrated(v1(null, "SUBSCRIPTION_ENDED")).entitlement)
    }

    /** Never turned on: it stays off (their messages would go to the AI provider), but the offer shows once more. */
    @Test
    fun translationNeverTurnedOnStaysOffAndIsOfferedAgain() {
        val s = migrated(
            v1 {
                this[booleanPreferencesKey("off_strip_dismissed")] = true
                this[booleanPreferencesKey("off_banner_dismissed")] = true
            },
        )
        assertEquals(AiAccess.None, s.resolve(now))
        assertFalse(s.freeKeyDue(now))
        assertFalse(s.offStripDismissed)
        assertFalse(s.offBannerDismissed)
        assertTrue(s.freeNews)
        // Dismissed again after the update, it stays dismissed.
        val p = mutablePreferencesOf()
        AccessStore.encode(s.copy(offBannerDismissed = true), p)
        assertTrue(AccessStore.decode(p) { false }.offBannerDismissed)
    }

    @Test
    fun theUsersOwnKeyStaysInUseAndANewInstallHasNoNews() {
        val own = migrated(v1("trial", ownKey = true) { this[longPreferencesKey("trial_ends_at")] = now - day })
        assertEquals(AiAccess.Byok, own.resolve(now))
        // Nothing is fetched until they leave their key.
        assertFalse(own.freeKeyDue(now))
        assertTrue(own.copy(ownKey = false).freeKeyDue(now))
        assertFalse(AccessStore.decode(preferencesOf()) { false }.freeNews)
    }

    // ---- the free plan's week ----------------------------------------------------------------------------------

    @Test
    fun theWeekBeginsOnMondayAtMidnightUtc() {
        fun at(s: String) = java.time.Instant.parse(s).toEpochMilli()
        val monday = at("2026-12-14T00:00:00Z")
        assertEquals(monday, FreeWeek.start(monday))
        assertEquals(monday, FreeWeek.start(at("2026-12-16T15:30:00Z")))
        assertEquals(monday, FreeWeek.start(at("2026-12-20T23:59:59Z")))
        assertEquals(at("2026-12-21T00:00:00Z"), FreeWeek.next(at("2026-12-20T23:59:59Z")))
        assertEquals(at("2026-12-28T00:00:00Z"), FreeWeek.next(at("2026-12-21T00:00:00Z")))
        assertEquals(at("2026-12-21T00:00:00Z"), AiAccess.Free.resetsAt(at("2026-12-16T15:30:00Z")))
        assertEquals(5L, AiAccess.Subscribed(Tier.PLUS, 5L).resetsAt(now))
        assertNull(AiAccess.None.resetsAt(now))
    }

    @Test
    fun theAllowanceStartsOverEachWeekAndSoDoDismissals() {
        val monday = FreeWeek.start(now)
        val used = StoredAccess(entitlement = Entitlement.Free(), baseline = AllowanceBaseline(0.5, 0.0, now))
        assertEquals(AllowanceBaseline(0.5, 0.0, now), used.allowanceBaseline(now))
        val period = used.allowancePeriod(now)
        val dismissed = used.copy(usedUpDismissedFor = period)
        assertTrue(dismissed.usedUpDismissed(FreeWeek.next(now) - 1))

        // The next week: all of it, counting calls since Monday; the banner is that week's own.
        val next = FreeWeek.next(now)
        assertEquals(AllowanceBaseline(0.5, 0.5, next), used.allowanceBaseline(next + 3 * day))
        assertFalse(dismissed.usedUpDismissed(next))
        assertFalse(period == used.allowancePeriod(next))
        assertEquals(monday + 7 * day, next)
        // After a reinstall only what was left came with the key, for that week.
        val left = StoredAccess(entitlement = Entitlement.Free(), baseline = AllowanceBaseline(0.5, 0.2, now))
        assertEquals(0.6, left.allowanceBaseline(now)!!.usedFraction(0.0), 1e-9)
        assertEquals(0.0, left.allowanceBaseline(next)!!.usedFraction(0.0), 1e-9)
    }

    @Test
    fun modesResolveFromTheStoredState() {
        // The free plan has no end, and is on while its key is still to come.
        assertEquals(AiAccess.Free, StoredAccess(entitlement = Entitlement.Free()).resolve(now + 3_000 * day))
        assertEquals(AiAccess.Free, StoredAccess(entitlement = Entitlement.Free(keyPending = true)).resolve(now))
        assertEquals(AiAccess.Ended, StoredAccess(ended = true).resolve(now))

        val sub = StoredAccess(entitlement = Entitlement.Subscription(Tier.STANDARD, now + day))
        assertEquals(AiAccess.Subscribed(Tier.STANDARD, now + day), sub.resolve(now))
        // Not renewing: no "Renews" or "Resets" date, but the period still ends.
        assertEquals(
            AiAccess.Subscribed(Tier.STANDARD, null, periodEndsAt = now + day, canceled = true),
            sub.copy(entitlement = Entitlement.Subscription(Tier.STANDARD, now + day, false)).resolve(now),
        )

        // Plus with a switch to Transmit set: still Plus, renewing (as Transmit) on the same day.
        val switch = PlanSwitch(Tier.STANDARD, now + day)
        val switching = StoredAccess(entitlement = Entitlement.Subscription(Tier.PLUS, now + day, pendingSwitch = switch))
        assertEquals(AiAccess.Subscribed(Tier.PLUS, now + day, pendingSwitch = switch), switching.resolve(now))
        // A switch needs a renewal, so none shows for a plan that won't renew.
        assertNull((switching.copy(entitlement = Entitlement.Subscription(Tier.PLUS, now + day, false, switch)).resolve(now) as AiAccess.Subscribed).pendingSwitch)
    }

    @Test
    fun aPlanWithRenewalOffWorksUntilItsEndAndThenTheFreePlanTakesOver() {
        val canceled = StoredAccess(entitlement = Entitlement.Subscription(Tier.PLUS, now + day, autoRenewing = false))
        val shown = canceled.resolve(now) as AiAccess.Subscribed
        assertTrue(shown.canceled)
        assertEquals(now + day, shown.endsAt)
        assertNull(shown.renewsAt)
        assertTrue(shown.canUseAi)
        // On the day, with the app open (the minute ticks re-resolve), before the Worker has said so.
        assertFalse(canceled.freeKeyDue(now))
        assertEquals(AiAccess.Free, canceled.resolve(now + day))
        assertTrue(canceled.freeKeyDue(now + day))
        // Renewing: no end date, and the same moment is just the renewal (the Worker reports the new period).
        val renewing = StoredAccess(entitlement = Entitlement.Subscription(Tier.PLUS, now + day)).resolve(now + day) as AiAccess.Subscribed
        assertFalse(renewing.canceled)
        assertNull(renewing.endsAt)
    }

    @Test
    fun ownKeyWinsButKeepsTheEntitlementForLater() {
        val s = StoredAccess(ownKey = true, entitlement = Entitlement.Subscription(Tier.PLUS, null))
        assertSame(AiAccess.Byok, s.resolve(now))
        assertTrue(s.hasManaged(now))
        assertTrue(StoredAccess(ownKey = true, entitlement = Entitlement.Free()).hasManaged(now))
        assertFalse(StoredAccess(ownKey = true).hasManaged(now))
    }

    @Test
    fun onlyManagedModesAreManagedAndOnlyByokShowsAiDetails() {
        val modes = listOf(AiAccess.None, AiAccess.Free, AiAccess.Subscribed(Tier.PLUS, null), AiAccess.Ended, AiAccess.Byok)
        assertEquals(listOf(false, true, true, false, false), modes.map { it.isManaged })
        assertEquals(listOf(false, true, true, false, true), modes.map { it.canUseAi })
        assertEquals(listOf(false, false, false, false, true), modes.map { it.showsAiDetails })
    }

    @Test
    fun managedModesUseTheFixedModelAndCounts() {
        val mine = AppSettings(
            provider = ProviderType.ANTHROPIC, translateModel = "claude-opus-5-5", tutorModel = "claude-opus-5-5",
            translateEffort = Effort.HIGH, tutorEffort = Effort.MAX, contextMessages = 2,
        )
        val managed = mine.forAccess(AiAccess.Free)
        assertEquals(ProviderType.OPENROUTER, managed.provider)
        assertEquals("google/gemma-4-31b-it", managed.translateModel)
        assertEquals("google/gemma-4-31b-it", managed.tutorModel)
        assertEquals(Effort.DEFAULT, managed.translateEffort)
        assertEquals(Effort.DEFAULT, managed.tutorEffort)
        assertEquals(8, managed.contextMessages)
        // The user's own choices are untouched, for BYOK and for showing in Advanced.
        assertSame(mine, mine.forAccess(AiAccess.Byok))
        assertSame(mine, mine.forAccess(AiAccess.None))
    }

    @Test
    fun allowanceIsCountedFromTheLedgerOnTopOfTheLastReading() {
        val b = AllowanceBaseline(allowanceUsd = 4.5, remainingUsd = 4.5, at = now)
        assertEquals(0.0, b.usedFraction(0.0), 1e-9)
        assertEquals(0.5, b.usedFraction(2.25), 1e-9)
        assertEquals(1.0, b.usedFraction(9.0), 1e-9)
        assertEquals(0.9, AllowanceBaseline(0.5, 0.1, now).usedFraction(0.05), 1e-9)
        assertEquals(85, AllowanceView(0.857, null).percent)
        assertTrue(AllowanceView(0.8, null).nearlyUsedUp)
        assertFalse(AllowanceView(0.79, null).nearlyUsedUp)
    }

    @Test
    fun workerErrorsMapToWhatTheAppShows() {
        fun code(error: String, reason: String? = null, state: String? = null) =
            (AccessErrorCode.resultFor(error, reason, state) as AccessResult.Failed).error.code
        assertEquals(AccessErrorCode.DEVICE_NOT_SUPPORTED, code("integrity_failed", reason = "device_integrity"))
        assertEquals(AccessErrorCode.NOT_FROM_PLAY, code("integrity_failed", reason = "app_not_recognized"))
        assertEquals(AccessErrorCode.NOT_FROM_PLAY, code("integrity_failed", reason = "unlicensed"))
        assertEquals(AccessErrorCode.SERVICE, code("integrity_failed", reason = "token_expired"))
        assertEquals(AccessErrorCode.PAYMENT_PROBLEM, code("purchase_not_active", state = "on_hold"))
        assertEquals(AccessErrorCode.PAYMENT_PENDING, code("purchase_not_active", state = "pending"))
        assertEquals(AccessErrorCode.NO_PURCHASE, code("purchase_invalid", reason = "token_unknown"))
        assertEquals(AccessErrorCode.BUSY, code("busy"))
        assertEquals(AccessErrorCode.SERVICE, code("upstream_error"))
        assertEquals(AccessErrorCode.SERVICE, code("something_new"))

        val limited = AccessErrorCode.resultFor("rate_limited", retryAfterSeconds = 3600) as AccessResult.Failed
        assertEquals(AccessErrorCode.RATE_LIMITED, limited.error.code)
        assertEquals(3_600_000L, limited.error.retryAfterMs)
        assertEquals(AccessResult.Ended, AccessErrorCode.resultFor("purchase_not_active", state = "refunded"))
        assertNull((AccessErrorCode.resultFor("busy") as AccessResult.Failed).error.retryAfterMs)
    }
}
