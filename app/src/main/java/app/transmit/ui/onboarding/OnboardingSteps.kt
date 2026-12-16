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

    /** Turn on translation: only when the app couldn't turn it on by itself. */
    const val TRANSLATION = 3

    /**
     * Where onboarding opens. With the role already held (granted, then the app was left before
     * translation was turned on, for minutes or days), at "Make Transmit your texting app", which carries on to the inbox by itself.
     * In RCS mode (Google Messages paired, or paired before: an install from before 1.1.0 that paired but never
     * finished, turning translation on failed or it isn't from Play), at pairing, which carries on as 1.0.9 did once
     * paired: translation on by itself, or Turn on translation. Otherwise at the start, as it always has.
     */
    fun first(mode: AppMode): Int = when (mode) {
        AppMode.SMS -> TEXTING_APP
        AppMode.RCS -> PAIR
        else -> LANGUAGES
    }

    /** Whether opening at [first] carries on by itself, as if the role had just been granted. */
    fun resumesSetUp(mode: AppMode): Boolean = mode == AppMode.SMS

    /** Whether opening at [first] carries on by itself once Google Messages is connected, as if just paired. */
    fun resumesPairing(mode: AppMode): Boolean = mode == AppMode.RCS

    /** After the languages: "Make Transmit your texting app", or pairing in RCS mode (see [shown]). */
    fun afterLanguages(mode: AppMode): Int = shown(TEXTING_APP, mode)

    /**
     * The step to show for [step]: in RCS mode the texting-app step is pairing. Someone who paired Google Messages
     * (an existing user, or a new one who chose RCS) is never asked to make Transmit their texting app in onboarding.
     */
    fun shown(step: Int, mode: AppMode): Int = if (step == TEXTING_APP && mode == AppMode.RCS) PAIR else step

    /**
     * Back from [step]. Pairing returns to "Make Transmit your texting app" (to the languages in RCS mode); Turn on
     * translation to the step that led to it: pairing when Google Messages is paired ([mode] RCS), otherwise the
     * texting-app step.
     */
    fun back(step: Int, mode: AppMode): Int = when (step) {
        TRANSLATION -> if (mode == AppMode.RCS) PAIR else TEXTING_APP
        PAIR -> if (mode == AppMode.RCS) LANGUAGES else TEXTING_APP
        else -> LANGUAGES
    }

    /** The dot lit for [step]: pairing is the other way through step 2, so it shares its dot. */
    fun dot(step: Int): Int = when (step) {
        LANGUAGES -> 0
        TEXTING_APP, PAIR -> 1
        else -> 2
    }

    /** How many dots: Turn on translation only exists when the app couldn't do it by itself, so it counts only then. */
    fun dots(step: Int): Int = if (step == TRANSLATION) 3 else 2
}
