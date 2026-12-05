package app.transmit.ui.onboarding

import app.transmit.transport.AppMode

/** Onboarding's steps and how it moves between them, as pure functions ([OnboardingScreen] shows them). */
object OnboardingSteps {
    /** What you're practicing. */
    const val LANGUAGES = 0

    /** "Make Transmit your texting app": the SMS role. */
    const val TEXTING_APP = 1

    /** Pairing with Google Messages instead ("Use RCS with Google Messages instead"). */
    const val PAIR = 2

    /** Turn on translation: only when the free week can't start. */
    const val TRANSLATION = 3

    /**
     * Where onboarding opens. With the role already held (granted, then the app was left before the free week
     * started, for minutes or days), at "Make Transmit your texting app", which carries on to the inbox by itself.
     * Otherwise at the start, as it always has.
     */
    fun first(mode: AppMode): Int = if (mode == AppMode.SMS) TEXTING_APP else LANGUAGES

    /** Whether opening at [first] carries on by itself, as if the role had just been granted. */
    fun resumesSetUp(mode: AppMode): Boolean = mode == AppMode.SMS

    /**
     * Back from [step]. Pairing returns to "Make Transmit your texting app"; Turn on translation to the step that led
     * to it: pairing when Google Messages is paired ([mode] RCS), otherwise the texting-app step.
     */
    fun back(step: Int, mode: AppMode): Int = when (step) {
        TRANSLATION -> if (mode == AppMode.RCS) PAIR else TEXTING_APP
        PAIR -> TEXTING_APP
        else -> LANGUAGES
    }

    /** The dot lit for [step]: pairing is the other way through step 2, so it shares its dot. */
    fun dot(step: Int): Int = when (step) {
        LANGUAGES -> 0
        TEXTING_APP, PAIR -> 1
        else -> 2
    }

    /** How many dots: Turn on translation only exists when the free week couldn't start, so it counts only then. */
    fun dots(step: Int): Int = if (step == TRANSLATION) 3 else 2
}
