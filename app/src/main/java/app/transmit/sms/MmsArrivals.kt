package app.transmit.sms

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Each MMS is stored once. A carrier may send the same M-Notification.ind again (its content location is the MMS's
 * address at the MMSC), during the download or after it, and pushes can arrive at the same time. So the check and the
 * insert run one arrival at a time, and a downloaded MMS keeps its content location (as AOSP's RetrieveTransaction
 * does), so a notice that comes again after the download finds it too. A download of an MMS already stored (the same
 * Message-ID, or its content location) isn't stored again.
 */
internal class MmsArrivals(private val store: Store) {
    /** What's already in the phone's MMS store. Called only inside the lock. */
    interface Store {
        /** A row (a notice waiting to download, or a downloaded MMS) has this content location. */
        fun hasLocation(location: String): Boolean

        /** A downloaded MMS with this Message-ID, or this content location, is stored already. */
        fun hasRetrieved(messageId: String?, location: String?): Boolean
    }

    private val lock = Mutex()

    /** A notice for [location]: [insert] runs only if nothing has that location yet; null when it's a repeat. */
    suspend fun <T : Any> notice(location: String, insert: suspend () -> T?): T? = lock.withLock {
        if (store.hasLocation(location)) null else insert()
    }

    /** A download finished: [insert] runs only if the MMS isn't stored yet; null when it's a copy. */
    suspend fun <T : Any> retrieved(messageId: String?, location: String?, insert: suspend () -> T?): T? = lock.withLock {
        if (store.hasRetrieved(messageId?.takeIf { it.isNotBlank() }, location?.takeIf { it.isNotBlank() })) null else insert()
    }
}
