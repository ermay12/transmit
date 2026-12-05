package app.transmit.messaging

import kotlinx.coroutines.flow.StateFlow

/**
 * Where a workspace's messages come from and go through: Google Messages for Web in RCS mode
 * ([app.transmit.gm.GmTransport]), the phone's own SMS/MMS in SMS mode ([app.transmit.sms.SmsTransport]), or the
 * reviewer demo's sample chats ([app.transmit.demo.DemoInbox]). The inbox, chats, notifications and share targets see
 * only this; nothing outside a transport's own package knows which one it is, except through [capabilities].
 */
interface Transport : Inbox, Outbox, Link {
    val capabilities: Capabilities
}

/**
 * What differs between transports, so the UI hides what one can't do rather than offering it and failing. Message
 * fields say the rest per message ([Message.replyable], [Reaction.photomoji], [Conversation.archivedOnPhone]).
 */
data class Capabilities(
    /**
     * Reactions are the transport's own (Google Messages tracks them, photomoji included). Otherwise a reaction travels
     * as tapback text (`Loved “…”`, see [Reactions]) and the chat shows tapback texts as reactions.
     */
    val nativeReactions: Boolean,
    /** Photomoji, pictures people react with, can arrive. */
    val photomoji: Boolean,
    /** A message can quote another as a reply ([Outbox.sendToThread]'s replyTo; only where [Message.replyable]). */
    val replies: Boolean,
    /** The phone's own archive is known ([Conversation.archivedOnPhone]); otherwise archiving is Transmit's only. */
    val archiveOnPhone: Boolean,
    /** An MMS not downloaded yet can be fetched from Transmit ([Inbox.download]); otherwise only the phone can. */
    val downloadsMms: Boolean,
    /** New conversations can be started ([Inbox.threadIdFor]). The demo has only its sample chats. */
    val newChats: Boolean,
    /**
     * Google Messages stays the phone's texting app and alerts to each text too (RCS mode), so Home offers the tip
     * that quiets its alerts. Not in SMS mode, where Transmit is the texting app.
     */
    val doubleAlerts: Boolean,
)

/** The connection behind an inbox, as the inbox and chats show it. */
interface Link {
    val connection: StateFlow<LinkState>

    /** False until the conversation list has first arrived, so an empty one isn't mistaken for no chats. */
    val synced: StateFlow<Boolean>

    /** Takes the connection back after another session took it over ([LinkIssue.InUseElsewhere]). */
    fun useHere()
}

/**
 * How a [Link] is doing, in terms every transport shares. Google Messages reports them all; an SMS link is
 * [LinkState.Connected] for as long as SMS mode lasts (losing the role changes the mode instead), and the demo's always.
 */
sealed interface LinkState {
    /** Nothing linked: never paired, or the pairing removed. There is nothing to read. */
    data object Unlinked : LinkState

    /** The link stopped working (Google Messages ended the pairing); [reason] says why, for the user. */
    data class Lost(val reason: String) : LinkState

    /** Being set up (pairing under way). The inbox doesn't offer linking over it. */
    data object Linking : LinkState

    /** Linked, and connecting. */
    data object Connecting : LinkState

    /** Linked and up. [issue] is set when messages may not be flowing all the same. */
    data class Connected(val issue: LinkIssue? = null) : LinkState

    /** There's something to read and send through, even if it isn't connected this moment. */
    val linked: Boolean get() = this !is Unlinked && this !is Lost
}

/** Why messages may not be flowing although the link is up. */
sealed interface LinkIssue {
    /** Another session took the connection over (Messages for Web open elsewhere); [Link.useHere] takes it back. */
    data object InUseElsewhere : LinkIssue

    /** The phone isn't answering. */
    data object PhoneSilent : LinkIssue

    /** Something else, said in [text]. */
    data class Trouble(val text: String) : LinkIssue
}

/** A transport couldn't do what was asked; [message] is fit to show the user. */
open class TransportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Marks an exception thrown because the transport can't be reached right now (Google Messages not connected, the
 * phone not answering). Its message says so, for the user, and is shown as is.
 */
interface TransportUnavailable {
    /** What New chat and Share say when this stops a chat from starting; null to show the message. */
    val startChatMessage: String? get() = null
}

/**
 * What a transport tells the app as messages come and go, the same for every transport: the app
 * ([app.transmit.AppContainer]) alerts, translates and refreshes notifications. A transport calls these after its own
 * store has the change.
 */
interface TransportEvents {
    /**
     * New incoming messages of a conversation, by [Message.key]: one that just arrived, or the ones that came while
     * Transmit couldn't hear (oldest first). Alerts once for the call, and translates each.
     */
    suspend fun incoming(threadId: Long, keys: List<String>)

    /** Other people just reacted to the user's messages in a conversation: alerts once for the call. */
    suspend fun reacted(threadId: Long, reactions: List<NewReaction>)

    /** A conversation was read elsewhere (on the phone), maybe only up to a message: newer ones can still be unread. */
    suspend fun readElsewhere(threadId: Long)

    /** A message the user sent in [threadId] failed. */
    suspend fun sendFailed(threadId: Long)

    /** The conversation is open on screen, so it gets no notifications. */
    fun isOnScreen(threadId: Long): Boolean
}
