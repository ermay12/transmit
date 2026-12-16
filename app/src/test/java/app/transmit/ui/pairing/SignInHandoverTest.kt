package app.transmit.ui.pairing

import app.transmit.ui.pairing.SignInHandover.Companion.POLLS_LOADED
import app.transmit.ui.pairing.SignInHandover.Companion.POLLS_LOADING
import app.transmit.ui.pairing.SignInHandover.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A sign-in without all of Google's cookies is never passed on, and never leaves the user waiting for good. */
class SignInHandoverTest {
    private val handover = SignInHandover()

    private fun waitOut(loaded: Boolean, polls: Int) =
        repeat(polls - 1) { assertEquals(Step.WAIT, handover.poll(complete = false, loaded = loaded)) }

    @Test
    fun doneAsSoonAsEveryCookieIsThere() {
        assertEquals(Step.WAIT, handover.poll(complete = false, loaded = false))
        assertEquals(Step.DONE, handover.poll(complete = true, loaded = false))
    }

    @Test
    fun loadsTheHandoverOnceMoreThenGivesUp() {
        waitOut(loaded = true, polls = POLLS_LOADED)
        assertEquals(Step.RELOAD, handover.poll(complete = false, loaded = true))
        handover.pageChanged()
        waitOut(loaded = true, polls = POLLS_LOADED)
        assertEquals(Step.GIVE_UP, handover.poll(complete = false, loaded = true))
    }

    @Test
    fun cookiesThatComeWithTheReloadCount() {
        waitOut(loaded = true, polls = POLLS_LOADED)
        assertEquals(Step.RELOAD, handover.poll(complete = false, loaded = true))
        assertEquals(Step.DONE, handover.poll(complete = true, loaded = true))
    }

    @Test
    fun aSlowPageGetsLongerButNotForever() {
        waitOut(loaded = false, polls = POLLS_LOADING)
        assertEquals(Step.RELOAD, handover.poll(complete = false, loaded = false))
    }

    @Test
    fun thePageFinishingStartsTheWaitOver() {
        waitOut(loaded = false, polls = POLLS_LOADING)
        handover.pageChanged()
        waitOut(loaded = true, polls = POLLS_LOADED)
        assertEquals(Step.RELOAD, handover.poll(complete = false, loaded = true))
    }

    private val account = "SID=a; HSID=b; SSID=c; APISID=d; SAPISID=e; __Secure-1PSIDTS=f; NID=g"

    @Test
    fun theMessagesCookieIsRequired() {
        assertNull(GoogleSignInCookies.parse(null))
        assertNull(GoogleSignInCookies.parse(account))
        assertNull(GoogleSignInCookies.parse("$account; OSID="))
        assertNull(GoogleSignInCookies.parse("OSID=h"))
    }

    @Test
    fun onlyThePairingCookiesAreTaken() {
        assertEquals(
            mapOf("SID" to "a", "HSID" to "b", "SSID" to "c", "APISID" to "d", "SAPISID" to "e", "__Secure-1PSIDTS" to "f", "OSID" to "h=="),
            GoogleSignInCookies.parse("$account; OSID=h=="),
        )
    }
}
