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
        assertFalse(OnboardingSteps.resumesPairing(AppMode.ONBOARDING))
        assertEquals(TEXTING_APP, OnboardingSteps.afterLanguages(AppMode.ONBOARDING))
    }

    /**
     * Paired before 1.1.0 but never finished (turning translation on failed, or a GitHub copy): it carries on from pairing as
     * 1.0.9 did, to the free week or Turn on translation, and never sees "Make Transmit your texting app".
     */
    @Test
    fun pairedButNeverFinishedCarriesOnFromPairing() {
        assertEquals(PAIR, OnboardingSteps.first(AppMode.RCS))
        assertTrue(OnboardingSteps.resumesPairing(AppMode.RCS))
        assertFalse(OnboardingSteps.resumesSetUp(AppMode.RCS))
        assertEquals(PAIR, OnboardingSteps.afterLanguages(AppMode.RCS))
        assertEquals(LANGUAGES, OnboardingSteps.back(PAIR, AppMode.RCS))
        assertEquals(PAIR, OnboardingSteps.back(TRANSLATION, AppMode.RCS))
        // Whatever step is saved, RCS mode never shows the texting-app step.
        for (step in listOf(LANGUAGES, TEXTING_APP, PAIR, TRANSLATION)) {
            assertTrue(OnboardingSteps.shown(step, AppMode.RCS) != TEXTING_APP)
        }
        assertEquals(PAIR, OnboardingSteps.shown(TEXTING_APP, AppMode.RCS))
        assertEquals(TEXTING_APP, OnboardingSteps.shown(TEXTING_APP, AppMode.ONBOARDING))
        assertEquals(TEXTING_APP, OnboardingSteps.shown(TEXTING_APP, AppMode.SMS))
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
