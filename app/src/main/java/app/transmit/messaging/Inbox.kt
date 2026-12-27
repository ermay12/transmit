package app.transmit.messaging

import android.net.Uri
import kotlinx.coroutines.flow.Flow

/**
 * The conversations the inbox and chats show, from a [Transport]: Google Messages for Web ([app.transmit.gm.GmInbox]),
 * the phone's own SMS/MMS in SMS mode, or the reviewer demo's sample chats, which live only in memory.
 *
 * Thread ids and message keys are the transport's own and opaque to everything else: a key is unique across
 * transports (each gives its keys a prefix of its own), and thread ids don't collide (Google Messages' are offset past
 * the phone's). Callers never take a key apart.
 */
interface Inbox {
    /** True once there's anything to read (for Google Messages, once paired; for SMS, while Transmit holds the role). */
    fun canRead(): Boolean

    /** Emits whenever conversations or messages change. */
    val changes: Flow<Unit>

    /**
     * Conversations, newest first. A conversation's [Conversation.snippetKey] is the [Message.key] of the message its
     * preview shows ([message] finds it), so the preview's translation is the one the chat shows for that message.
     */
    suspend fun conversations(limit: Int = Int.MAX_VALUE): List<Conversation>

    suspend fun groupPhotoForThread(threadId: Long): Uri?

    suspend fun recipientsForThread(threadId: Long): List<String>

    /**
     * Whether [threadId] can be read but not answered here ([Conversation.readOnly]): an RCS group or business chat, in
     * SMS mode or while RCS is off in Google Messages. The chat says so in place of the compose bar. It can change
     * while the chat is open; [changes] emits then.
     */
    suspend fun readOnly(threadId: Long): Boolean = false

    /**
     * The conversation with exactly [recipients] that can be answered here (not [readOnly]), created if there's none
     * yet. Throws a [TransportException] when it
     * can't be had now (a [TransportUnavailable] one when not connected), with a message for the user.
     */
    suspend fun threadIdFor(recipients: Collection<String>): Long

    /**
     * The newest [limit] messages (before [beforeMs]), newest first. Without [beforeMs] this may also fetch newer or
     * older ones from the source; with it, only what's already on the device is read and nothing is fetched (chat
     * search, and the context for translating an inbox preview or a notification, which mustn't make the source send
     * the whole thread).
     */
    suspend fun messages(threadId: Long, limit: Int, beforeMs: Long? = null): List<Message>

    suspend fun message(key: String): Message?

    /**
     * Asks for messages older than the oldest held for [threadId]; they arrive through [changes]. False when there
     * are none to ask for: the conversation's start was reached, or nothing is connected.
     */
    fun requestOlder(threadId: Long): Boolean

    /** The message that tapback text [r], sent at [reactionDate] in [threadId], refers to. */
    suspend fun reactionTarget(threadId: Long, reactionDate: Long, r: Reactions.Parsed): Message?

    /** The newest [limit] received messages of [threadId] not read yet, oldest first: what its notification stacks. */
    suspend fun unreadIncoming(threadId: Long, limit: Int = 8): List<Message>

    /** The conversations with anything unread. */
    suspend fun unreadThreadIds(): Set<Long>

    suspend fun markThreadRead(threadId: Long)

    suspend fun deleteMessage(m: Message)

    suspend fun deleteThread(threadId: Long)

    /**
     * Starts downloading MMS [m] ([Message.mmsPending]); it arrives through [changes]. Throws a [TransportException]
     * whose message tells the user what to do instead where the transport can't ([Capabilities.downloadsMms]).
     */
    suspend fun download(m: Message)

    /** The name of the SIM with subscription [subId] ([Message.subId]), where the phone has more than one; else null. */
    fun simLabel(subId: Int): String?
}

/** Sending in a conversation of an [Inbox]. */
interface Outbox {
    /**
     * Queues [text] and [attachments] for [threadId] and returns the key of the message with the text. [prepare] runs
     * with that key before the message appears. [replyTo] is the [Message.key] of the message this one replies to.
     */
    suspend fun sendToThread(
        threadId: Long,
        text: String,
        attachments: List<OutgoingAttachment> = emptyList(),
        replyTo: String? = null,
        prepare: suspend (key: String) -> Unit = {},
    ): SendResult

    /** Sends a failed message again. */
    suspend fun retry(message: Message): SendResult?

    /**
     * Adds, switches or removes this user's reaction: as the transport's own reaction, or as tapback text where it
     * has none ([Capabilities.nativeReactions]).
     */
    suspend fun react(message: Message, emoji: String)
}

/** A message queued by [Outbox.sendToThread]: its conversation and its [Message.key]. */
data class SendResult(val threadId: Long, val key: String)
