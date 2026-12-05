package app.transmit.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyticsTest {
    private val g = "https://accounts.google.com"

    @Test
    fun signInSteps() {
        assertEquals("loading", Analytics.signInStep(null))
        assertEquals("loading", Analytics.signInStep("not a url"))
        assertEquals("choose_account", Analytics.signInStep("$g/AccountChooser?continue=https://messages.google.com/web/config"))
        assertEquals("email", Analytics.signInStep("$g/v3/signin/identifier?continue=x&flowName=GlifWebSignIn"))
        assertEquals("password", Analytics.signInStep("$g/v3/signin/challenge/pwd?TL=abc"))
        assertEquals("choose_method", Analytics.signInStep("$g/v3/signin/challenge/selection"))
        assertEquals("verify", Analytics.signInStep("$g/v3/signin/challenge/dp"))
        assertEquals("verify", Analytics.signInStep("$g/v3/signin/challenge/ipp/collect"))
        assertEquals("rejected", Analytics.signInStep("$g/v3/signin/rejected?rrk=46"))
        assertEquals("recovery", Analytics.signInStep("$g/signin/v2/recoveryidentifier"))
        assertEquals("create_account", Analytics.signInStep("$g/lifecycle/flows/signup"))
        assertEquals("interstitial", Analytics.signInStep("$g/speedbump/idvreenable"))
        assertEquals("interstitial", Analytics.signInStep("https://gds.google.com/web/recoveryoptions"))
        assertEquals("messages", Analytics.signInStep("https://messages.google.com/web/config"))
        assertEquals("other", Analytics.signInStep("$g/CheckCookie"))
    }

    @Test
    fun signInPageKeepsOnlyHostAndPlainPathWords() {
        val page = Analytics.signInPage("$g/v3/signin/challenge/pwd?Email=someone%40gmail.com&TL=AHk2x#frag")
        assertEquals("accounts.google.com/v3/signin/challenge/pwd", page)
        assertFalse("@" in page || "gmail" in page)
        // Tokens and numbers in the path don't leave the phone.
        assertEquals("accounts.google.com/b/*/signin/*", Analytics.signInPage("$g/b/0/signin/AHk2xQ9zLmN0pQ"))
        assertEquals("", Analytics.signInPage(null))
    }

    @Test
    fun eventsBeforeStartAreDropped() {
        // No Firebase in unit tests: logging must be a no-op, not a crash.
        Analytics.trialStarted()
        Analytics.googleSignInLeft("$g/v3/signin/challenge/pwd")
        Analytics.pairingFailed("no_phone", "find_phone")
        Analytics.firstChatOpened()
        Analytics.firstMessageSent(translated = true)
        Analytics.setTester(true)
        assertFalse(Analytics.isTester)
    }

    /** SMS mode's events: fixed names (Google Ads imports `paired`) and fixed-word parameters only. */
    @Test
    fun smsModeEvents() {
        val events = mutableListOf<Pair<String, Map<String, String>>>()
        val properties = mutableListOf<Pair<String, String?>>()
        Analytics.sink = object : Analytics.Sink {
            override fun event(name: String, params: Map<String, String>) {
                events += name to params
            }

            override fun property(name: String, value: String?) {
                properties += name to value
            }
        }
        Analytics.flags = MemoryFlags()
        try {
            Analytics.paired("google", mode = "rcs")
            Analytics.smsRoleRequested("onboarding", via = "dialog")
            Analytics.smsRoleRequested("onboarding", via = "settings")
            Analytics.smsRoleGranted("onboarding")
            Analytics.smsRoleDenied("connect")
            Analytics.smsRoleLost()
            Analytics.rcsBannerTapped()
            Analytics.rcsSetupOpenedMessages("inbox", opened = "messages")
            Analytics.rcsSetupReturned(switched = true)
        } finally {
            Analytics.sink = null
            Analytics.flags = null
        }
        assertEquals(
            listOf(
                "paired" to mapOf("method" to "google", "mode" to "rcs"),
                "sms_role_requested" to mapOf("from" to "onboarding", "via" to "dialog"),
                "sms_role_requested" to mapOf("from" to "onboarding", "via" to "settings"),
                "sms_role_granted" to mapOf("from" to "onboarding"),
                "sms_role_denied" to mapOf("from" to "connect"),
                "sms_role_lost" to emptyMap(),
                "rcs_banner_tapped" to emptyMap(),
                "rcs_setup_opened_messages" to mapOf("from" to "inbox", "opened" to "messages"),
                "rcs_setup_returned" to mapOf("switched" to "yes"),
            ),
            events,
        )
        // Pairing sets the mode user property first, so the conversion carries it.
        assertEquals(listOf("mode" to "rcs"), properties)
        // Names Firebase accepts: at most 40 characters, letters, digits and underscores, no reserved prefix.
        for ((name, params) in events) {
            assertTrue(name, Regex("[a-z][a-z0-9_]{0,39}").matches(name))
            assertFalse(name, name.startsWith("google_") || name.startsWith("firebase_") || name.startsWith("ga_"))
            params.keys.forEach { assertTrue(it, Regex("[a-z][a-z0-9_]{0,39}").matches(it)) }
        }
    }

    /** `paired` is a Google Ads conversion: one per install, whichever way and however often the user connects. */
    @Test
    fun pairedCountsOncePerInstall() {
        val events = mutableListOf<String>()
        val properties = mutableListOf<Pair<String, String?>>()
        Analytics.sink = object : Analytics.Sink {
            override fun event(name: String, params: Map<String, String>) {
                events += "$name ${params["mode"]}"
            }

            override fun property(name: String, value: String?) {
                properties += name to value
            }
        }
        try {
            // A new user in SMS mode, who later connects Google Messages, then pairs again from Settings.
            Analytics.flags = MemoryFlags()
            Analytics.paired("sms_role", mode = "sms")
            Analytics.paired("google", mode = "rcs")
            Analytics.paired("google", mode = "rcs")
            assertEquals(listOf("paired sms"), events)
            // The mode property still follows the user.
            assertEquals(listOf("sms", "rcs", "rcs"), properties.map { it.second })

            // An install that paired in an earlier version sent it then.
            events.clear()
            Analytics.flags = MemoryFlags()
            Analytics.pairedBefore()
            Analytics.paired("sms_role", mode = "sms")
            assertEquals(emptyList<String>(), events)

            // Before start (no flags), nothing is sent.
            Analytics.flags = null
            Analytics.paired("google", mode = "rcs")
            assertEquals(emptyList<String>(), events)
        } finally {
            Analytics.sink = null
            Analytics.flags = null
        }
    }

    private class MemoryFlags : Analytics.Flags {
        private val set = mutableSetOf<String>()
        override fun isSet(key: String) = key in set
        override fun claim(key: String) = set.add(key)
    }

    @Test
    fun milestonesCountAsDoneBeforeStart() {
        // So nothing sets up a watch for a milestone that can't be sent.
        assertTrue(Analytics.done(Analytics.FIRST_TRANSLATION_SEEN))
    }
}
