package app.transmit.transport

/**
 * The transport the user chose, persisted ([ModeStore]): SMS mode (Transmit is the default SMS app and reads the
 * phone's own SMS/MMS) or RCS mode (Google Messages stays the SMS app and Transmit works through Messages for Web).
 * See docs/product/sms-mode.md.
 */
enum class TransportMode {
    /** Neither yet: a new install. */
    NONE,
    SMS,
    RCS,
}

/** What the mode rules ([ModeRules.resolve]) decide the app shows and runs on, re-decided whenever anything changes. */
enum class AppMode {
    /** Transmit holds the SMS role: the inbox is the phone's SMS/MMS. */
    SMS,

    /** Google Messages for Web: paired, or paired before (the inbox offers pairing again, as it always has). */
    RCS,

    /**
     * The user was in SMS mode and the role went elsewhere (to Google Messages, say): "Connect Google Messages", or
     * take the role back. Without the role or a pairing there is nothing to read.
     */
    CONNECT_GOOGLE_MESSAGES,

    /** Nothing set up yet. */
    ONBOARDING,
}

/** The mode rules of docs/product/sms-mode.md, as pure functions. */
object ModeRules {
    /**
     * In order: holding the SMS role means SMS mode; else a Google Messages pairing means RCS mode; else a user who was
     * in SMS mode is asked to connect Google Messages; else a user who was in RCS mode stays there (unpaired or logged
     * out since, the inbox offers pairing again, as before SMS mode existed); else onboarding.
     *
     * A user leaving SMS mode is in RCS mode only once Google Messages is [gmConnected] (the phone answered), not
     * merely [gmPaired]: a pairing kept from before SMS mode can turn out to have expired, and then RCS mode's
     * Disconnected inbox has no way back to SMS. Until then they stay on Connect Google Messages, which reconnects a
     * pairing that still works by itself.
     */
    fun resolve(roleHeld: Boolean, gmPaired: Boolean, gmConnected: Boolean, stored: TransportMode): AppMode = when {
        roleHeld -> AppMode.SMS
        gmPaired && (gmConnected || stored != TransportMode.SMS) -> AppMode.RCS
        stored == TransportMode.SMS -> AppMode.CONNECT_GOOGLE_MESSAGES
        stored == TransportMode.RCS -> AppMode.RCS
        else -> AppMode.ONBOARDING
    }

    /** The mode to store once [mode] is decided: the one in use; otherwise [stored] stays. */
    fun remembered(mode: AppMode, stored: TransportMode): TransportMode = when (mode) {
        AppMode.SMS -> TransportMode.SMS
        AppMode.RCS -> TransportMode.RCS
        AppMode.CONNECT_GOOGLE_MESSAGES, AppMode.ONBOARDING -> stored
    }

    /**
     * The mode an install from before modes existed starts with: anyone who has paired (a pairing now, or onboarding
     * finished, which took one) stays in RCS mode and sees nothing new; an install that never got past pairing gets
     * the new onboarding.
     */
    fun migrated(gmPaired: Boolean, onboarded: Boolean): TransportMode =
        if (gmPaired || onboarded) TransportMode.RCS else TransportMode.NONE

    /**
     * Whose messages the inbox shows in [mode]. Only SMS mode reads the phone's SMS/MMS; everywhere else it's Google
     * Messages', since that's where onboarding's and Connect Google Messages' pairing lead.
     */
    fun transport(mode: AppMode): TransportMode = if (mode == AppMode.SMS) TransportMode.SMS else TransportMode.RCS
}
