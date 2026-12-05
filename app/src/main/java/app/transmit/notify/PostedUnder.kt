package app.transmit.notify

import app.transmit.transport.TransportMode

/**
 * The transport a conversation notification was posted under. Thread ids are each transport's own, so a notification
 * from SMS mode must never act in RCS mode (or the other way): its reply, Mark as read and tap would reach another
 * conversation. Losing the SMS role ends the process, so the change is often seen only at the next start, when the
 * notifications still up were posted under the transport just left ([Notifier.checkTransportAtStart]).
 */
internal object PostedUnder {
    /** What's stored, as a transport. Nothing stored: notifications from before 1.1.0, Google Messages' (RCS). */
    fun read(stored: String?): TransportMode =
        stored?.let { name -> TransportMode.entries.firstOrNull { it.name == name } } ?: TransportMode.RCS

    /** At start: the notifications up were posted under [stored], so they all go when [current] is another. */
    fun mustClear(stored: String?, current: TransportMode): Boolean = read(stored) != current

    /**
     * A reply, Mark as read or tap from a notification posted under [posted] is stale in [current]: it's ignored and
     * the notification goes. [posted] null (an intent that doesn't say, such as one from before 1.1.0) isn't.
     */
    fun stale(posted: String?, current: TransportMode): Boolean = posted != null && posted != current.name
}
