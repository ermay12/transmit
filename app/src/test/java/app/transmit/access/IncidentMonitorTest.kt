package app.transmit.access

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The incident banner: what the Worker's answer becomes, when it's asked, and what dismissing does. */
@OptIn(ExperimentalCoroutinesApi::class)
class IncidentMonitorTest {
    private var reply: WorkerReply = ok("null")
    private var asked = 0
    private val dismissed = MutableStateFlow<String?>(null)

    private fun ok(incident: String) = WorkerReply.Ok(Json.parseToJsonElement("""{"incident":$incident}""").jsonObject)
    private fun slow(updatedAt: String = "2026-12-17T01:00:00.000Z", id: String = "1") =
        ok("""{"id":"$id","title":"Translations are slow","message":"Texts still arrive.","startedAt":"2026-12-17T01:00:00.000Z","updatedAt":"$updatedAt"}""")

    private fun TestScope.monitor() =
        IncidentMonitor({ asked++; reply }, dismissed, { dismissed.value = it }, backgroundScope, { currentTime })

    private fun TestScope.open(m: IncidentMonitor) = backgroundScope.launch { m.watch() }.also { runCurrent() }

    @Test
    fun anIncidentShowsWhileItLastsAndGoesWhenItEnds() = runTest {
        val m = monitor()
        open(m)
        assertNull(m.current.value)
        reply = slow()
        advanceTimeBy(IncidentMonitor.POLL_MS); runCurrent()
        assertEquals("Translations are slow", m.current.value?.title)
        assertEquals("Texts still arrive.", m.current.value?.message)
        reply = ok("null")
        advanceTimeBy(IncidentMonitor.POLL_MS); runCurrent()
        assertNull(m.current.value)
    }

    @Test
    fun aFailedCallChangesNothing() = runTest {
        val m = monitor()
        reply = WorkerReply.Offline(IOException("offline"))
        open(m)
        assertNull(m.current.value)
        reply = slow()
        advanceTimeBy(IncidentMonitor.POLL_MS); runCurrent()
        for (failed in listOf(WorkerReply.Offline(IOException("offline")), WorkerReply.Error(500, "internal_error"), WorkerReply.Error(404, "not_found"))) {
            reply = failed
            advanceTimeBy(IncidentMonitor.POLL_MS); runCurrent()
            assertEquals("Translations are slow", m.current.value?.title)
        }
    }

    @Test
    fun comingStraightBackDoesntAskAgainUnlessTheLastCallFailed() = runTest {
        val m = monitor()
        open(m).cancel()
        assertEquals(1, asked)
        advanceTimeBy(IncidentMonitor.GAP_MS - 1)
        open(m).cancel()
        assertEquals(1, asked)
        advanceTimeBy(1)
        reply = WorkerReply.Offline(IOException("offline"))
        open(m).cancel()
        assertEquals(2, asked)
        // That one got no answer, so the next return asks again at once.
        open(m).cancel()
        assertEquals(3, asked)
    }

    @Test
    fun nothingIsAskedWhileTheAppIsAway() = runTest {
        val m = monitor()
        open(m).cancel()
        advanceTimeBy(10 * IncidentMonitor.POLL_MS); runCurrent()
        assertEquals(1, asked)
    }

    @Test
    fun dismissedItStaysAwayUntilThereIsNewsOrAnotherIncident() = runTest {
        val m = monitor()
        reply = slow()
        open(m)
        m.dismiss(m.current.value!!); runCurrent()
        assertNull(m.current.value)
        advanceTimeBy(IncidentMonitor.POLL_MS); runCurrent()
        assertNull(m.current.value)
        // The app started again: still dismissed.
        val restarted = monitor()
        open(restarted)
        assertNull(restarted.current.value)

        reply = slow(updatedAt = "2026-12-17T02:00:00.000Z")
        advanceTimeBy(IncidentMonitor.POLL_MS); runCurrent()
        assertEquals("Translations are slow", m.current.value?.title)
        m.dismiss(m.current.value!!); runCurrent()
        reply = slow(id = "2")
        advanceTimeBy(IncidentMonitor.POLL_MS); runCurrent()
        assertEquals("Translations are slow", m.current.value?.title)
    }

    @Test
    fun anAnswerThatMakesNoSenseShowsNothing() {
        fun read(incident: String) = Incident.from(ok(incident).body)
        for (bad in listOf("null", "\"down\"", "[]", "{}", """{"id":"1","title":" "}""", """{"id":"1","title":null,"message":"m"}""")) assertNull(bad, read(bad))
        assertNull(Incident.from(Json.parseToJsonElement("{}").jsonObject))
        assertNull(read("""{"id":"1","title":"t"}""")!!.message)
        val long = read("""{"id":"1","title":"${"t".repeat(500)}","message":"${"m".repeat(5000)}"}""")!!
        assertEquals(80, long.title.length)
        assertEquals(300, long.message!!.length)
    }

    @Test
    fun theCallSaysNothingAboutTheUser() = runBlocking {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse().setBody("""{"incident":{"id":"1","title":"Slow","message":"m","updatedAt":"u"}}"""))
        val body = (WorkerApi(OkHttpClient(), server.url("/").toString()).status() as WorkerReply.Ok).body
        assertEquals(Incident("Slow", "m", "1@u"), Incident.from(body))
        val request = server.takeRequest()
        assertEquals("GET /v1/status HTTP/1.1", request.requestLine)
        assertEquals(0, request.bodySize)
        assertEquals(setOf("host", "connection", "accept-encoding", "user-agent"), request.headers.names().map { it.lowercase() }.toSet())
        server.shutdown()
    }
}
