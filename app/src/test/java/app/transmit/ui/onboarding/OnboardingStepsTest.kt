package app.transmit.ui.onboarding

import app.transmit.transport.AppMode
import app.transmit.ui.onboarding.OnboardingSteps.LANGUAGES
import app.transmit.ui.onboarding.OnboardingSteps.PAIR
import app.transmit.ui.onboarding.OnboardingSteps.TEXTING_APP
import app.transmit.ui.onboarding.OnboardingSteps.TRANSLATION
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The new first run: Languages → Make Transmit your texting app (or pairing instead) → inbox. */
class OnboardingStepsTest {
    @Test
    fun aNewInstallStartsWithLanguages() {
        assertEquals(LANGUAGES, OnboardingSteps.first(AppMode.ONBOARDING))
        assertFalse(OnboardingSteps.resumesSetUp(AppMode.ONBOARDING))
        // Paired but never finished (as before SMS mode): from the start, as it always was.
        assertEquals(LANGUAGES, OnboardingSteps.first(AppMode.RCS))
        assertFalse(OnboardingSteps.resumesSetUp(AppMode.RCS))
    }

    /** Granted the role, then left before the free week started: back at step 2, which carries on to the inbox. */
    @Test
    fun holdingTheRoleCarriesOnFromStep2() {
        assertEquals(TEXTING_APP, OnboardingSteps.first(AppMode.SMS))
        assertTrue(OnboardingSteps.resumesSetUp(AppMode.SMS))
    }

    @Test
    fun backFromPairingReturnsToTheTextingAppStep() {
        assertEquals(TEXTING_APP, OnboardingSteps.back(PAIR, AppMode.ONBOARDING))
        assertEquals(LANGUAGES, OnboardingSteps.back(TEXTING_APP, AppMode.ONBOARDING))
    }

    @Test
    fun backFromTurnOnTranslationReturnsTheWayItCame() {
        assertEquals(PAIR, OnboardingSteps.back(TRANSLATION, AppMode.RCS))
        assertEquals(TEXTING_APP, OnboardingSteps.back(TRANSLATION, AppMode.SMS))
    }

    @Test
    fun pairingSharesStep2sDot() {
        assertEquals(listOf(0, 1, 1, 2), listOf(LANGUAGES, TEXTING_APP, PAIR, TRANSLATION).map(OnboardingSteps::dot))
        assertEquals(2, OnboardingSteps.dots(TEXTING_APP))
        assertEquals(2, OnboardingSteps.dots(PAIR))
        assertEquals(3, OnboardingSteps.dots(TRANSLATION))
    }
}
