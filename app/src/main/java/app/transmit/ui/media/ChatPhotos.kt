package app.transmit.ui.media

import app.transmit.messaging.Attachment
import app.transmit.messaging.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/** A photo of the chat: [attachment] of the message [messageKey]. */
data class ChatPhoto(val messageKey: String, val attachment: Attachment) {
    /** The same photo's, also once the full file has replaced its thumbnail (which changes [Attachment.uri]). */
    val id get() = "$messageKey/${attachment.partId}"
}

/** The photos of [messages] (newest first) that can be shown, in the order they were sent: oldest first. */
internal fun photosOf(messages: List<Message>): List<ChatPhoto> = messages.asReversed()
    .flatMap { m -> m.attachments.filter { it.isImage && !it.pending }.map { ChatPhoto(m.key, it) } }
    .distinctBy { it.id }

/**
 * The photos of a chat, for swiping through them. They come from [cached], every cached message of the chat, newest
 * first, not just those the chat's list has loaded, read again whenever [changes] says the cache changed.
 */
class ChatPhotos(
    private val cached: suspend () -> List<Message>,
    private val changes: Flow<Unit>,
    /** Asks for messages older than the oldest cached; false when there's nothing older to ask for. */
    private val requestOlder: () -> Boolean,
    private val work: CoroutineContext = Dispatchers.Default,
) {
    /** Every photo, oldest first, for as long as it's collected. */
    fun all(): Flow<List<ChatPhoto>> =
        merge(flowOf(Unit), changes).conflate().map { photosOf(cached()) }.distinctUntilChanged().flowOn(work)

    /**
     * The user is at the oldest photos: asks the phone for older messages until one has a photo (it arrives through
     * [all]), a few pages at most.
     */
    suspend fun lookFurtherBack() {
        var messages = cached()
        val oldest = photosOf(messages).firstOrNull()?.id
        repeat(LOOK_BACK_PAGES) {
            if (!requestOlder()) return
            val had = messages.size
            messages = withTimeoutOrNull(PAGE_MS) {
                merge(flowOf(Unit), changes).conflate().map { cached() }.first { it.size > had }
            } ?: return
            if (photosOf(messages).firstOrNull()?.id != oldest) return
        }
    }

    internal companion object {
        /** Pages (of 50 messages) fetched from the phone for one look further back. */
        const val LOOK_BACK_PAGES = 4
        /** How long one page may take to arrive before the look back stops. */
        const val PAGE_MS = 10_000L
    }
}
