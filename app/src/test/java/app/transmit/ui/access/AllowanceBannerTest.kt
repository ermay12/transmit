package app.transmit.ui.access

import app.transmit.R
import app.transmit.TestStrings
import app.transmit.access.AiAccess
import app.transmit.access.AllowanceView
import app.transmit.access.EndReason
import app.transmit.access.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowanceBannerTest {
    private val day = 86_400_000L
    private val trial = AiAccess.Trial(System.currentTimeMillis() + 3 * day)
    private val standard = AiAccess.Subscribed(Tier.STANDARD, System.currentTimeMillis() + 20 * day)
    private val plus = AiAccess.Subscribed(Tier.PLUS, System.currentTimeMillis() + 20 * day)

    private fun used(percent: Int, resets: Long? = null) = AllowanceView(percent / 100.0, resets)

    private fun AllowanceBannerContent.texts() = listOfNotNull(TestStrings.resolve(title), body?.let(TestStrings::resolve), action?.let(TestStrings::text))

    @Test
    fun noAiOffersTheFreeWeekAndCanBeDismissedForGood() {
        val b = allowanceBanner(AiAccess.None, null)!!
        assertEquals(listOf("Translation is off", "7 days free. No card needed.", "Start your free week"), b.texts())
        assertEquals(BannerDismiss.TRANSLATION_OFF, b.dismiss)
        assertEquals(BannerAction.START_TRIAL, b.does)
        assertFalse(b.ownKeyLink)

        // Not installed from Play: the Play version first, the user's own key second.
        val notFromPlay = allowanceBanner(AiAccess.None, null, canBuy = false)!!
        assertEquals(
            listOf("Translation is off", "The free week needs Transmit installed from Google Play.", "Get Transmit on Google Play"),
            notFromPlay.texts(),
        )
        assertEquals(BannerDismiss.TRANSLATION_OFF, notFromPlay.dismiss)
        assertEquals(BannerAction.GET_PLAY, notFromPlay.does)
        assertTrue(notFromPlay.ownKeyLink)
    }

    @Test
    fun anEndedFreeWeekHasOneNameAndStays() {
        for (reason in listOf(EndReason.TRIAL_EXPIRED, EndReason.TRIAL_USED_UP)) {
            val b = allowanceBanner(AiAccess.Ended(reason), null)!!
            assertEquals(listOf("Your free week has ended", "Subscribe or use your own AI key to keep translating.", "Subscribe"), b.texts())
            assertNull(b.dismiss)
        }
        // A free week whose AI is spent reads the same before it's marked ended.
        assertEquals("Your free week has ended", TestStrings.resolve(allowanceBanner(trial, used(100))!!.title))
        // Not installed from Play: the Play version, then the user's own key. Never a dead end.
        val own = allowanceBanner(AiAccess.Ended(EndReason.SUBSCRIPTION_ENDED), null, canBuy = false)!!
        assertEquals(
            listOf("Your subscription has ended", "Subscriptions need Transmit installed from Google Play.", "Get Transmit on Google Play"),
            own.texts(),
        )
        assertEquals(BannerAction.GET_PLAY, own.does)
        assertTrue(own.ownKeyLink)
    }

    @Test
    fun onAPlayInstallAnEndedPlanOffersSubscribeThenTheUsersOwnKey() {
        val stopped = EndReason.entries.map { allowanceBanner(AiAccess.Ended(it), null)!! } + allowanceBanner(trial, used(100))!!
        for (b in stopped) {
            assertEquals(R.string.plan_subscribe, b.action)
            assertEquals(BannerAction.PLANS, b.does)
            // Paying is never the only way on.
            assertTrue(b.ownKeyLink)
        }
    }

    @Test
    fun nearlyUsedUpIsDismissibleUntilThePeriodResets() {
        assertNull(allowanceBanner(trial, used(79)))
        val t = allowanceBanner(trial, used(85))!!
        assertEquals(listOf("You've used 85% of your free week's AI", "Subscribe to keep translating after it runs out.", "Subscribe"), t.texts())
        assertEquals(BannerDismiss.NEARLY_USED_UP, t.dismiss)

        val s = allowanceBanner(standard, used(90, resets = standard.renewsAt))!!
        assertEquals(listOf("You've used 90% of this month's AI", "Resets <date>.", "Upgrade"), s.texts())
        assertEquals(BannerDismiss.NEARLY_USED_UP, s.dismiss)
        // Plus has nothing to upgrade to.
        assertNull(allowanceBanner(plus, used(90))!!.action)
    }

    @Test
    fun notInstalledFromPlayNothingAsksToBuy() {
        val t = allowanceBanner(trial, used(85), canBuy = false)!!
        assertEquals(listOf("You've used 85% of your free week's AI"), t.texts())
        val s = allowanceBanner(standard, used(100, resets = standard.renewsAt), canBuy = false)!!
        assertEquals(listOf("You've used this month's AI", "Resets <date>."), s.texts())
        for (b in listOf(t, s)) assertFalse(b.texts().any { "Subscribe" in it || "Plus" in it })
    }

    /** A chat's strip when automatic translation stopped on a used-up month carries the next step. */
    @Test
    fun theUsedUpStripInAChatSaysWhatsNext() {
        fun UsedUpStrip.texts() = listOfNotNull(TestStrings.resolve(text), "Upgrade to Plus".takeIf { upgrade }, resets?.let(TestStrings::resolve))
        // Transmit: Upgrade to Plus, which opens the plans.
        assertEquals(listOf("You've used this month's AI", "Upgrade to Plus"), usedUpStrip(standard, canBuy = true)!!.texts())
        assertEquals("Upgrade to Plus", TestStrings.text(R.string.plan_upgrade))
        // Plus, or Transmit where nothing can be bought: when it resets.
        assertEquals(listOf("You've used this month's AI", "Resets <date>"), usedUpStrip(plus, canBuy = true)!!.texts())
        assertEquals(listOf("You've used this month's AI", "Resets <date>"), usedUpStrip(standard, canBuy = false)!!.texts())
        // Renewal off: there's no reset to promise.
        assertEquals(listOf("You've used this month's AI"), usedUpStrip(AiAccess.Subscribed(Tier.PLUS, null), canBuy = true)!!.texts())
        // A free week that runs out has ended: the ENDED handling covers it, not this strip.
        assertNull(usedUpStrip(trial, canBuy = true))
        assertNull(usedUpStrip(AiAccess.Ended(EndReason.TRIAL_USED_UP), canBuy = true))
    }

    /** The free week starts on its own at pairing, so Home says it's running, but only from its second day. */
    @Test
    fun theFreeWeekNoticeWaitsForDayTwoAndTheLastDayHasItsOwn() {
        val start = 1_000_000_000_000L
        val week = AiAccess.Trial(start + 7 * day)
        // Day one stays quiet.
        assertNull(freeWeekBanner(week, start))
        assertNull(freeWeekBanner(week, start + day - 1))
        // Day two onwards: the days left, then the plans, and the user's own key so paying isn't the only way on.
        val days = freeWeekBanner(week, start + day)!!
        assertEquals(listOf("Free week: 6 days left", "See plans"), days.texts())
        assertEquals(BannerDismiss.FREE_WEEK_DAYS, days.dismiss)
        assertEquals(BannerAction.PLANS, days.does)
        assertTrue(days.ownKeyLink)
        assertEquals("Free week: 2 days left", TestStrings.resolve(freeWeekBanner(week, start + 5 * day + 1)!!.title))
        // The last 24 hours: a notice of its own, so dismissing the days-left one doesn't hide it.
        val last = freeWeekBanner(week, start + 6 * day)!!
        assertEquals(listOf("Last day of your free week", "Subscribe or use your own AI key to keep translating.", "See plans"), last.texts())
        assertEquals(BannerDismiss.FREE_WEEK_LAST_DAY, last.dismiss)
        assertTrue(last.ownKeyLink)
        // Over, not a free week, or nothing to buy: nothing.
        assertNull(freeWeekBanner(week, start + 7 * day))
        assertNull(freeWeekBanner(standard, start + 3 * day))
        assertNull(freeWeekBanner(AiAccess.None, start + 3 * day))
        assertNull(freeWeekBanner(week, start + 3 * day, canBuy = false))
    }

    @Test
    fun theFreeWeekFailureReasonsNeverSayTrial() {
        for (code in app.transmit.access.AccessErrorCode.entries) {
            val text = TestStrings.text(AccessText.trialFailure(code))
            assertFalse(text, text.contains("trial", ignoreCase = true))
        }
        assertEquals("Today's free weeks are all taken. Try again tomorrow.", TestStrings.text(R.string.trial_failed_full))
    }
}
