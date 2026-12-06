package app.transmit.transport

/**
 * The screen the app is rooted at: what every open of the app shows first, and what it moves to when the mode changes
 * under it (the SMS role granted or given away, Google Messages paired). See docs/product/sms-mode.md.
 */
enum class Root {
    /** Languages, then "Make Transmit your texting app" (or pairing with Google Messages instead). */
    ONBOARDING,

    /** The inbox: the phone's SMS/MMS in SMS mode, Google Messages' in RCS mode. */
    INBOX,

    /** The user was in SMS mode and the role went elsewhere: pair with Google Messages, or take the role back. */
    CONNECT_GOOGLE_MESSAGES,
}

/** The routing rules, as pure functions, so they can be tested without a screen. */
object Roots {
    /**
     * Where the app is rooted for [mode] (from [ModeRules.resolve]) and whether onboarding was finished.
     * - Stored SMS without the role: Connect Google Messages, on every open, however long ago the role went.
     * - Nothing set up: onboarding. An onboarded install with nothing stored yet is an existing user whose one-time
     *   migration ([ModeResolver.migrate]) hasn't run: it becomes RCS mode, so it goes straight to the inbox rather
     *   than flashing onboarding.
     * - SMS or RCS mode: the inbox once onboarding is done. Before then, onboarding: the role was granted or Google
     *   Messages paired, and the free week is still to start (it may have failed, or the app was left mid-way).
     *   Existing RCS users finished onboarding long ago, so they see nothing new.
     */
    fun of(mode: AppMode, onboarded: Boolean): Root = when (mode) {
        AppMode.CONNECT_GOOGLE_MESSAGES -> Root.CONNECT_GOOGLE_MESSAGES
        AppMode.ONBOARDING -> if (onboarded) Root.INBOX else Root.ONBOARDING
        AppMode.SMS, AppMode.RCS -> if (onboarded) Root.INBOX else Root.ONBOARDING
    }

    /**
     * Whether the plans screen opens by itself when the free week or a plan ends while the app is open. Not in SMS
     * mode, where Transmit is the phone's texting app: texting goes on with translation off, and the inbox's banner
     * offers the plans instead. RCS mode keeps what it always did.
     */
    fun plansOpenOnEnd(mode: AppMode): Boolean = mode != AppMode.SMS

    /** The inbox's "You will miss RCS group chats until you set up RCS" banner: SMS mode only. */
    fun rcsBanner(mode: AppMode): Boolean = mode == AppMode.SMS
}
