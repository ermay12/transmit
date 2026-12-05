package app.transmit.sms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** An MMS the carrier announces more than once is stored, downloaded and alerted once. */
class MmsArrivalsTest {
    /** The phone's MMS store as [MmsStore] uses it: notices (130) and downloaded MMS (132). */
    private class FakeStore : MmsArrivals.Store {
        data class Row(val id: Long, val type: Int, val location: String?, val messageId: String?)

        val rows = mutableListOf<Row>()
        private var nextId = 1L

        override fun hasLocation(location: String) = synchronized(rows) { rows.any { it.location == location } }

        override fun hasRetrieved(messageId: String?, location: String?) = synchronized(rows) {
            rows.any { r -> r.type == 132 && ((messageId != null && r.messageId == messageId) || (location != null && r.location == location)) }
        }

        fun insertNotice(location: String) = synchronized(rows) { Row(nextId++, 130, location, null).also { rows += it } }

        /** As [MmsStore.insertRetrieved]: the MMS keeps its notice's location, and the notice goes. */
        fun insertRetrieved(notice: Row, messageId: String?) = synchronized(rows) {
            rows.remove(notice)
            Row(nextId++, 132, notice.location, messageId).also { rows += it }
        }
    }

    private val location = "http://mmsc.example/m/abc123"

    @Test
    fun aNoticeThatComesAgainAfterTheDownloadIsSkipped() = runBlocking {
        val store = FakeStore()
        val arrivals = MmsArrivals(store)
        val notice = arrivals.notice(location) { store.insertNotice(location) }
        assertNotNull(notice)
        assertNotNull(arrivals.retrieved("mid-1", location) { store.insertRetrieved(notice!!, "mid-1") })
        // The carrier sends the same M-Notification.ind again: the downloaded MMS has its location.
        assertNull(arrivals.notice(location) { store.insertNotice(location) })
        assertEquals(listOf(132), store.rows.map { it.type })
    }

    @Test
    fun aNoticeThatComesAgainDuringTheDownloadIsSkipped() = runBlocking {
        val store = FakeStore()
        val arrivals = MmsArrivals(store)
        assertNotNull(arrivals.notice(location) { store.insertNotice(location) })
        assertNull(arrivals.notice(location) { store.insertNotice(location) })
        assertEquals(1, store.rows.size)
    }

    @Test
    fun pushesArrivingTogetherStoreOneNotice() = runBlocking {
        val store = FakeStore()
        val arrivals = MmsArrivals(store)
        val results = withContext(Dispatchers.Default) {
            (1..8).map {
                async {
                    arrivals.notice(location) {
                        // A slow insert: without the lock, every push would pass the check first.
                        delay(20)
                        store.insertNotice(location)
                    }
                }
            }.awaitAll()
        }
        assertEquals(1, results.count { it != null })
        assertEquals(1, store.rows.size)
    }

    @Test
    fun aSecondDownloadOfTheSameMmsIsNotStored() = runBlocking {
        val store = FakeStore()
        val arrivals = MmsArrivals(store)
        val first = store.insertNotice(location)
        // A second notice under another location (some carriers vary it), the same Message-ID.
        val second = store.insertNotice("$location?retry=1")
        assertNotNull(arrivals.retrieved("mid-1", location) { store.insertRetrieved(first, "mid-1") })
        assertNull(arrivals.retrieved("mid-1", "$location?retry=1") { store.insertRetrieved(second, "mid-1") })
        assertEquals(1, store.rows.count { it.type == 132 })
    }

    @Test
    fun withoutAMessageIdTheLocationTellsCopiesApart() = runBlocking {
        val store = FakeStore()
        val arrivals = MmsArrivals(store)
        val a = store.insertNotice(location)
        val b = store.insertNotice(location)
        assertNotNull(arrivals.retrieved(null, location) { store.insertRetrieved(a, null) })
        assertNull(arrivals.retrieved("", location) { store.insertRetrieved(b, null) })
        // A different MMS (another location, no Message-ID) is stored.
        val other = store.insertNotice("http://mmsc.example/m/other")
        assertNotNull(arrivals.retrieved(null, other.location) { store.insertRetrieved(other, null) })
    }
}
