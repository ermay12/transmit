package app.transmit.gm

import android.content.ContextWrapper
import app.transmit.data.ContactsRepository
import app.transmit.data.KeyVault
import app.transmit.data.db.TransmitDao
import app.transmit.gm.proto.Conversation
import app.transmit.gm.proto.ConversationType
import app.transmit.gm.proto.Participant
import app.transmit.gm.proto.RCSChats
import app.transmit.gm.proto.RCSSettings
import app.transmit.gm.proto.SIMCard
import app.transmit.gm.proto.Settings
import app.transmit.gm.proto.SmallInfo
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/** RCS turned off in Google Messages: RCS groups can't be answered, and the same people can be texted by SMS/MMS. */
class GmBridgeRcsOffTest {
    private val gmDao = FakeGmDao()
    /** What the phone was asked to open, by whether it could be an RCS group. */
    private val asked = mutableListOf<Boolean>()

    private fun TestScope.bridge() = GmBridge(
        secrets = object : KeyVault {
            override fun get(name: String): String? = null
            override fun put(name: String, value: String?) = Unit
        },
        gmDao = gmDao,
        dao = Proxy.newProxyInstance(TransmitDao::class.java.classLoader, arrayOf(TransmitDao::class.java)) { _, _, _ -> null } as TransmitDao,
        contacts = ContactsRepository(object : ContextWrapper(null) {}),
        mediaDir = File(System.getProperty("java.io.tmpdir"), "gm-bridge-test"),
        scope = backgroundScope,
        onIncoming = { _, _ -> },
        onReacted = { _, _ -> },
        onReadElsewhere = { },
        isOnScreen = { false },
        onLoggedOut = {},
    )

    private fun conversation(id: String, type: ConversationType, vararg numbers: String, lastMs: Long = 1_000) =
        Conversation.newBuilder().setConversationID(id).setType(type).setIsGroupChat(numbers.size > 1).setLastMessageTimestamp(lastMs * 1000)
            .addAllParticipants(
                numbers.map { Participant.newBuilder().setID(SmallInfo.newBuilder().setParticipantID("p$it").setNumber(it)).setIsVisible(true).build() },
            )
            .build()

    private fun settings(rcs: Boolean?, vararg sims: Boolean) = GmEvent.SettingsUpdate(
        Settings.newBuilder()
            .addAllSIMCards(sims.map { SIMCard.newBuilder().setRCSChats(RCSChats.newBuilder().setEnabled(it)).build() })
            .apply { if (rcs != null) setRCSSettings(RCSSettings.newBuilder().setIsEnabled(rcs)) }
            .build(),
    )

    private suspend fun GmBridge.open(phoneOpens: Conversation, vararg numbers: String) =
        threadFor(numbers.toList()) { rcsGroup -> asked += rcsGroup; phoneOpens }

    private val rcsGroup = conversation("10", ConversationType.RCS, ANA, BEN)
    private val mmsGroup = conversation("11", ConversationType.SMS, ANA, BEN, lastMs = 500)

    @Test
    fun rcsIsOffOnlyWhenTheSwitchAndEverySimSaySo() = runTest {
        val bridge = bridge()
        assertFalse("not known yet", bridge.rcsOff.value)
        for ((event, off) in listOf(
            settings(true, true) to false,
            settings(false, false) to true,
            settings(false, false, true) to false,
            settings(true, false) to false,
            settings(null, false) to false,
        )) {
            bridge.handle(event)
            assertEquals("${event.settings}", off, bridge.rcsOff.value)
        }
    }

    @Test
    fun settingsWithoutSimsChangeNothing() = runTest {
        val bridge = bridge()
        bridge.handle(settings(false, false))
        bridge.handle(settings(true))
        assertTrue(bridge.rcsOff.value)
        bridge.handle(settings(true, true))
        bridge.handle(settings(false))
        assertFalse(bridge.rcsOff.value)
    }

    @Test
    fun onlyRcsGroupsAndBusinessesCantBeAnswered() = runTest {
        val bridge = bridge()
        val one = conversation("12", ConversationType.RCS, ANA)
        val business = conversation("13", ConversationType.RCS, "acme_x1y2z3w4_agent@rbm.goog")
        val all = listOf(rcsGroup, mmsGroup, one, business)
        assertEquals("RCS on", emptyList<Conversation>(), all.filter(bridge::cantSend))
        bridge.handle(settings(false, false))
        assertEquals("one person is texted by SMS instead", listOf(rcsGroup, business), all.filter(bridge::cantSend))
        bridge.handle(settings(true, true))
        assertEquals("back on", emptyList<Conversation>(), all.filter(bridge::cantSend))
    }

    @Test
    fun withRcsOnTheRcsGroupOpens() = runTest {
        val bridge = bridge()
        bridge.handle(settings(true, true))
        bridge.handle(GmEvent.ConversationUpdate(rcsGroup))
        assertEquals(GmMapping.threadId("10"), bridge.open(mmsGroup, ANA, BEN))
        assertEquals("the phone isn't asked", emptyList<Boolean>(), asked)
    }

    @Test
    fun withRcsOffTheirMmsGroupIsStarted() = runTest {
        val bridge = bridge()
        bridge.handle(settings(false, false))
        bridge.handle(GmEvent.ConversationUpdate(rcsGroup))
        assertEquals(GmMapping.threadId("11"), bridge.open(mmsGroup, ANA, BEN))
        assertEquals("not as an RCS group", listOf(false), asked)
        assertTrue("both are kept", gmDao.conversations().map { it.conversationId }.containsAll(listOf("10", "11")))
        // And found again without the phone, though the RCS group is newer.
        assertEquals(GmMapping.threadId("11"), bridge.open(rcsGroup, BEN, ANA))
        assertEquals(1, asked.size)
    }

    @Test
    fun thePhoneReopeningTheRcsGroupIsSaid() = runTest {
        val bridge = bridge()
        bridge.handle(settings(false, false))
        bridge.handle(GmEvent.ConversationUpdate(rcsGroup))
        val e = runCatching { bridge.open(rcsGroup, ANA, BEN) }.exceptionOrNull()
        assertTrue("$e", e is GmException && e.message.orEmpty().contains("RCS chat instead"))
    }

    @Test
    fun aNewGroupWithRcsOnMayBeRcs() = runTest {
        val bridge = bridge()
        assertEquals(GmMapping.threadId("10"), bridge.open(rcsGroup, ANA, BEN))
        assertEquals(listOf(true), asked)
    }

    private companion object {
        const val ANA = "+15555550102"
        const val BEN = "+15555550103"
    }
}
