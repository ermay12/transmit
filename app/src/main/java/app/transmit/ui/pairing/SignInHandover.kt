package app.transmit.ui.pairing

/**
 * Waits for Google to finish handing the sign-in over to messages.google.com, which sets a cookie of its own (OSID) on
 * top of the account's. Pairing needs it: Google refuses a session without it, so it's never passed on without.
 *
 * Asked every [POLL_MS] while a messages.google.com page shows. If the cookies don't come, the handover is loaded once
 * more, then given up, so nobody is left looking at a page that does nothing.
 */
internal class SignInHandover {
    enum class Step { WAIT, RELOAD, DONE, GIVE_UP }

    private var polls = 0
    private var reloaded = false

    /** A page started or finished loading: the wait starts over. */
    fun pageChanged() {
        polls = 0
    }

    /** [complete]: every cookie is there. [loaded]: the page finished loading; until then a slow network gets longer. */
    fun poll(complete: Boolean, loaded: Boolean): Step = when {
        complete -> Step.DONE
        ++polls < (if (loaded) POLLS_LOADED else POLLS_LOADING) -> Step.WAIT
        reloaded -> Step.GIVE_UP
        else -> {
            reloaded = true
            polls = 0
            Step.RELOAD
        }
    }

    companion object {
        const val POLL_MS = 500L
        const val POLLS_LOADED = 20
        const val POLLS_LOADING = 120
    }
}
