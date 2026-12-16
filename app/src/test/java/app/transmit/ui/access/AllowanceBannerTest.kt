package app.transmit.ui.access

import app.transmit.R
import app.transmit.TestStrings
import app.transmit.access.AiAccess
import app.transmit.access.AllowanceView
import app.transmit.access.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowanceBannerTest {
    private val day = 86_400_000L
    private val free = AiAccess.Free
    private val standard = AiAccess.Subscribed(Tier.STANDARD, System.currentTimeMillis() + 20 * day)
    private val plus = AiAccess.Subscribed(Tier.PLUS, System.currentTimeMillis() + 20 * day)

    private fun used(percent: Int, resets: Long? = null) = AllowanceView(percent / 100.0, resets)

    private fun AllowanceBannerContent.texts() = listOfNotNull(TestStrings.resolve(title), body?.let(TestStrings::resolve), action?.let(TestStrings::text))

    @Test
    fun noAiOffersToTurnItOnAndCanBeDismissedForGood() {
        val b = allowanceBanner(AiAccess.None, null)!!
        assertEquals(listOf("Translation is off", "Read your texts in the language you're practicing.", "Turn on"), b.texts())
        assertEquals(BannerDismiss.TRANSLATION_OFF, b.dismiss)
        assertEquals(BannerAction.TURN_ON, b.does)
        assertFalse(b.ownKeyLink)

        // Not installed from Play: the Play version first, the user's own key second.
        val notFromPlay = allowanceBanner(AiAccess.None, null, canBuy = false)!!
        assertEquals(
            listOf("Translation is off", "Translation needs Transmit installed from Google Play.", "Get Transmit on Google Play"),
            notFromPlay.texts(),
        )
        assertEquals(BannerDismiss.TRANSLATION_OFF, notFromPlay.dismiss)
        assertEquals(BannerAction.GET_PLAY, notFromPlay.does)
        assertTrue(notFromPlay.ownKeyLink)
    }

    /** The free plan says nothing about itself until a week runs out: no percentages, no countdown, no plan to see. */
    @Test
    fun theFreePlanIsSilentUntilTheWeekRunsOut() {
        for (percent in listOf(0, 50, 80, 99)) assertNull(allowanceBanner(free, used(percent)))
        assertNull(allowanceBanner(free, null))

        val b = allowanceBanner(free, used(100, resets = System.currentTimeMillis() + 2 * day))!!
        assertEquals(listOf("You've used this week's translations", "You can translate again from <day>.", "See plans"), b.texts())
        assertEquals(BannerAction.PLANS, b.does)
        // It can be put away until another week runs out.
        assertEquals(BannerDismiss.WEEK_USED_UP, b.dismiss)
    }

    @Test
    fun anEndedSubscriptionOffersSubscribeThenTheUsersOwnKeyAndStays() {
        val b = allowanceBanner(AiAccess.Ended, null)!!
        assertEquals(listOf("Your subscription has ended", "Subscribe or use your own AI key to keep translating.", "Subscribe"), b.texts())
        assertEquals(BannerAction.PLANS, b.does)
        // Paying is never the only way on.
        assertTrue(b.ownKeyLink)
        assertNull(b.dismiss)
        // Not installed from Play: the Play version, then the user's own key. Never a dead end.
        val own = allowanceBanner(AiAccess.Ended, null, canBuy = false)!!
        assertEquals(
            listOf("Your subscription has ended", "Subscriptions need Transmit installed from Google Play.", "Get Transmit on Google Play"),
            own.texts(),
        )
        assertEquals(BannerAction.GET_PLAY, own.does)
        assertTrue(own.ownKeyLink)
    }

    @Test
    fun nearlyUsedUpIsDismissibleUntilThePeriodResets() {
        assertNull(allowanceBanner(standard, used(79)))
        val s = allowanceBanner(standard, used(90, resets = standard.renewsAt))!!
        assertEquals(listOf("You've used 90% of this month's AI", "Resets <date>.", "Upgrade"), s.texts())
        assertEquals(BannerDismiss.NEARLY_USED_UP, s.dismiss)
        // Plus has nothing to upgrade to.
        assertNull(allowanceBanner(plus, used(90))!!.action)
    }

    @Test
    fun notInstalledFromPlayNothingAsksToBuy() {
        val t = allowanceBanner(free, used(100), canBuy = false)!!
        assertEquals(listOf("You've used this week's translations"), t.texts())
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
        // The free plan: when the next week begins.
        assertEquals(listOf("You've used this week's translations", "Resets <day>"), usedUpStrip(free, canBuy = true)!!.texts())
        assertNull(usedUpStrip(AiAccess.Ended, canBuy = true))
    }

    @Test
    fun theReasonsItCantBeTurnedOnNeverSayTrialOrFreeWeek() {
        for (code in app.transmit.access.AccessErrorCode.entries) {
            val text = TestStrings.text(AccessText.turnOnFailure(code))
            for (word in listOf("trial", "free week")) assertFalse(text, text.contains(word, ignoreCase = true))
        }
    }

    /** A passing problem offers to try again, never to pay for what's free. */
    @Test
    fun onlyADeviceThatCantHaveTheFreePlanIsOfferedSubscribe() {
        val codes = app.transmit.access.AccessErrorCode.entries
        assertEquals(listOf(app.transmit.access.AccessErrorCode.DEVICE_NOT_SUPPORTED), codes.filter(AccessText::canSubscribeAfter))
        for (code in listOf("NETWORK", "BUSY", "SERVICE")) assertTrue(code, AccessText.canRetry(app.transmit.access.AccessErrorCode.valueOf(code)))
        assertEquals(emptyList<Any>(), codes.filter { AccessText.canRetry(it) && AccessText.canSubscribeAfter(it) })
    }
}
