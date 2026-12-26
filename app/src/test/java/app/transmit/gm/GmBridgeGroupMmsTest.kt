package app.transmit.gm

import android.content.ContextWrapper
import app.transmit.data.ContactsRepository
import app.transmit.data.KeyVault
import app.transmit.data.db.TransmitDao
import app.transmit.gm.proto.Conversation
import app.transmit.gm.proto.MessageContent
import app.transmit.gm.proto.MessageInfo
import app.transmit.gm.proto.MessageStatus
import app.transmit.gm.proto.MessageStatusType
import app.transmit.gm.proto.Participant
import app.transmit.gm.proto.SmallInfo
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import app.transmit.gm.proto.Message as GmMessage

/**
 * A group MMS as Google Messages reports it: the notice says only who sent it, so while the phone downloads it the
 * message is in its sender's own chat. Then the same message, by id, is in the group's.
 */
class GmBridgeGroupMmsTest {
    private val gmDao = FakeGmDao()
    private val readElsewhere = mutableListOf<Long>()
    /** Each alert: the conversation, and its new messages. */
    private val alerts = mutableListOf<Pair<Long, List<String>>>()
    private var onScreen: Long? = null
    private val ana = GmMapping.threadId(ANA)
    private val group = GmMapping.threadId(GROUP)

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
        onIncoming = { threadId, keys -> alerts += threadId to keys },
        onReacted = { _, _ -> },
        onReadElsewhere = { readElsewhere += it },
        isOnScreen = { it == onScreen },
        onLoggedOut = {},
    )

    private fun conversation(id: String, lastMs: Long, latestId: String, unread: Boolean = true) = GmEvent.ConversationUpdate(
        Conversation.newBuilder().setConversationID(id).setUnread(unread).setLastMessageTimestamp(lastMs * 1000).setLatestMessageID(latestId)
            .addAllParticipants(
                (if (id == GROUP) listOf("2", "3") else listOf("2")).map {
                    Participant.newBuilder().setID(SmallInfo.newBuilder().setParticipantID(it).setNumber("+1555555010$it")).setIsVisible(true).build()
                },
            )
            .build(),
    )

    private fun message(id: String, conv: String, ms: Long, status: MessageStatusType, isOld: Boolean = false) = GmEvent.MessageUpdate(
        GmMessage.newBuilder().setMessageID(id).setConversationID(conv).setParticipantID("2").setTimestamp(ms * 1000)
            .setType(if (status == MessageStatusType.INCOMING_COMPLETE) 2 else 3)
            .setMessageStatus(MessageStatus.newBuilder().setStatus(status))
            .apply {
                if (status == MessageStatusType.INCOMING_COMPLETE) {
                    addMessageInfo(MessageInfo.newBuilder().setMessageContent(MessageContent.newBuilder().setContent("Message $id")))
                }
            }
            .build(),
        isOld = isOld,
    )

    private fun downloading(id: String, ms: Long, isOld: Boolean = false) = message(id, ANA, ms, MessageStatusType.INCOMING_AUTO_DOWNLOADING, isOld)

    private fun downloaded(id: String, ms: Long, conv: String = GROUP, isOld: Boolean = false) =
        message(id, conv, ms, MessageStatusType.INCOMING_COMPLETE, isOld)

    private suspend fun listed() = gmDao.conversations().map { it.threadId }

    private suspend fun unread(threadId: Long) = gmDao.unreadIncoming(threadId, 8).sortedBy { it.timestamp }.map { it.messageId }

    @Test
    fun aGroupMmsAlertsOnceInTheGroupAndLeavesNoEmptyChat() = runTest {
        val bridge = bridge()
        bridge.handle(conversation(GROUP, 1_000, "g0", unread = false))
        bridge.handle(downloading("x", 2_000))
        bridge.handle(conversation(ANA, 2_000, "x"))
        assertEquals("nothing to tell yet", emptyList<Any>(), alerts)

        bridge.handle(downloaded("x", 2_000))
        bridge.handle(conversation(GROUP, 2_000, "x"))
        runCurrent()

        assertEquals(listOf(group to listOf("gx")), alerts)
        assertEquals(listOf("x"), unread(group))
        assertEquals("the sender's chat held nothing else", listOf(group), listed())
    }

    @Test
    fun theGroupsUpdateBeforeTheMessageIsKept() = runTest {
        val bridge = bridge()
        bridge.handle(conversation(GROUP, 1_000, "g0", unread = false))
        bridge.handle(downloading("x", 2_000))
        bridge.handle(conversation(ANA, 2_000, "x"))
        // The group's conversation can name the message before the message itself comes again.
        bridge.handle(conversation(GROUP, 2_000, "x"))
        assertEquals(2_000L, gmDao.conversation(group)?.lastMessageAt)

        bridge.handle(downloaded("x", 2_000))
        runCurrent()
        assertEquals(listOf(group to listOf("gx")), alerts)
        assertEquals(listOf(group), listed())
    }

    @Test
    fun theSendersOwnChatGoesBackToItsLastMessage() = runTest {
        val bridge = bridge()
        bridge.handle(conversation(GROUP, 1_500, "g0", unread = false))
        bridge.handle(downloaded("a1", 1_000, conv = ANA))
        bridge.handle(conversation(ANA, 1_000, "a1", unread = false))
        alerts.clear()

        bridge.handle(downloading("x", 2_000))
        bridge.handle(conversation(ANA, 2_000, "x"))
        bridge.handle(downloaded("x", 2_000))
        bridge.handle(conversation(GROUP, 2_000, "x"))
        runCurrent()

        assertEquals(listOf(group, ana), listed())
        val row = gmDao.conversation(ana)!!
        assertEquals(1_000L, row.lastMessageAt)
        assertEquals(false, row.unread)
        assertEquals("a1", Conversation.parseFrom(row.proto).latestMessageID)
        assertEquals(listOf(group to listOf("gx")), alerts)
    }

    @Test
    fun anUpdateOfTheSendersChatThatComesLateChangesNothing() = runTest {
        val bridge = bridge()
        bridge.handle(conversation(GROUP, 1_000, "g0", unread = false))
        // The notice's own events after the group's: the phone doesn't keep the order across conversations.
        bridge.handle(downloaded("x", 2_000))
        bridge.handle(conversation(GROUP, 2_000, "x"))
        bridge.handle(downloading("x", 2_000))
        bridge.handle(conversation(ANA, 2_000, "x"))
        runCurrent()

        assertEquals(listOf("x"), unread(group))
        assertEquals(listOf(group), listed())
        assertEquals(listOf(group to listOf("gx")), alerts)
    }

    @Test
    fun aPictureInAOneToOneChatAlertsOnceItIsHere() = runTest {
        val bridge = bridge()
        bridge.handle(downloading("x", 2_000))
        bridge.handle(conversation(ANA, 2_000, "x"))
        assertEquals(emptyList<Any>(), alerts)
        bridge.handle(downloaded("x", 2_000, conv = ANA))
        // The phone sends a message again for any change to it.
        bridge.handle(downloaded("x", 2_000, conv = ANA))
        runCurrent()

        assertEquals(listOf(ana to listOf("gx")), alerts)
        assertEquals(listOf(ana), listed())
    }

    @Test
    fun aDownloadThatFailsOrWaitsForTheUserStillAlerts() = runTest {
        for (status in listOf(MessageStatusType.INCOMING_DOWNLOAD_FAILED, MessageStatusType.INCOMING_DOWNLOAD_FAILED_TOO_LARGE)) {
            alerts.clear()
            val bridge = bridge()
            bridge.handle(downloading("x$status", 2_000))
            bridge.handle(message("x$status", ANA, 2_000, status))
            assertEquals(listOf(ana to listOf("gx$status")), alerts)
        }
        // With automatic download off there is no download to wait for.
        alerts.clear()
        bridge().handle(message("y", ANA, 3_000, MessageStatusType.INCOMING_YET_TO_MANUAL_DOWNLOAD))
        assertEquals(listOf(ana to listOf("gy")), alerts)
    }

    @Test
    fun aFailedDownloadTriedAgainLeavesTheSendersNotification() = runTest {
        for (status in listOf(MessageStatusType.INCOMING_DOWNLOAD_FAILED, MessageStatusType.INCOMING_DOWNLOAD_FAILED_TOO_LARGE)) {
            gmDao.clearConversations()
            gmDao.clearMessages()
            readElsewhere.clear()
            val bridge = bridge()
            bridge.handle(conversation(GROUP, 1_000, "g0", unread = false))
            bridge.handle(message("x", ANA, 2_000, status))
            bridge.handle(conversation(ANA, 2_000, "x"))
            bridge.handle(conversation(GROUP, 2_000, "x"))
            assertEquals(2_000L, gmDao.conversation(group)?.lastMessageAt)
            bridge.handle(downloaded("x", 2_000))
            runCurrent()
            // Told to refresh, so the notification it put up for the sender's chat goes.
            assertEquals(listOf(ana), readElsewhere)
            assertEquals(listOf(group), listed())
        }
    }

    @Test
    fun havingTheSendersChatOpenDoesntReadTheGroupsMessage() = runTest {
        val bridge = bridge()
        bridge.handle(conversation(GROUP, 1_000, "g0", unread = false))
        onScreen = ana
        bridge.handle(downloading("x", 2_000))
        bridge.handle(downloaded("x", 2_000))
        assertEquals(listOf("x"), unread(group))
        assertEquals(listOf(group to listOf("gx")), alerts)
    }

    @Test
    fun aDownloadThatFinishedWhileOfflineAlertsAfterTheCatchUp() = runTest {
        val bridge = bridge()
        val now = System.currentTimeMillis()
        bridge.handle(conversation(GROUP, now - 60_000, "g0", unread = true))
        bridge.handle(downloading("x", now - 30_000))
        bridge.handle(GmEvent.ConnectionRestored)
        bridge.handle(downloaded("x", now - 30_000, isOld = true))
        assertEquals(emptyList<Any>(), alerts)

        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(listOf(group to listOf("gx")), alerts)
    }

    @Test
    fun aNoticeReplayedAfterAnOutageWaitsForItsDownload() = runTest {
        val bridge = bridge()
        val now = System.currentTimeMillis()
        bridge.handle(downloaded("a1", now - 60_000, conv = ANA))
        bridge.handle(conversation(ANA, now - 60_000, "a1", unread = true))
        alerts.clear()
        bridge.handle(GmEvent.ConnectionRestored)
        bridge.handle(downloading("x", now - 30_000, isOld = true))
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(emptyList<Any>(), alerts)

        bridge.handle(downloaded("x", now - 30_000))
        assertEquals(listOf(group to listOf("gx")), alerts)
    }

    @Test
    fun emptyChatsLeftByAnEarlierVersionGoAtTheNextSync() = runTest {
        val bridge = bridge()
        // As 1.2.2 left them: the message in the group, and the sender's chat still named after it.
        val conv = conversation(ANA, 2_000, "x").conversation
        gmDao.upsertConversations(listOf(GmMapping.conversationEntity(conv), GmMapping.conversationEntity(conversation(GROUP, 2_000, "x").conversation)))
        gmDao.upsertMessages(listOf(GmMapping.messageEntity(downloaded("x", 2_000).message, read = true)))

        bridge.settleOutdated()
        runCurrent()
        assertEquals(listOf(group), listed())
    }

    private companion object {
        /** Conversation ids: Ana's own chat, and a group she's in. */
        const val ANA = "7"
        const val GROUP = "8"
    }
}
