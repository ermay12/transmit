package app.transmit

import app.transmit.ai.BudgetManager
import app.transmit.ai.ChatPolicy
import app.transmit.ai.TranslationManager
import app.transmit.ai.Tutor
import app.transmit.data.ContactsRepository
import app.transmit.data.db.TransmitDao
import app.transmit.messaging.Capabilities
import app.transmit.messaging.Inbox
import app.transmit.messaging.Link
import app.transmit.messaging.Outbox
import app.transmit.messaging.Transport

/**
 * What the inbox and chats work on: the user's own messages through the transport the mode picks
 * ([AppContainer.live]: Google Messages in RCS mode, the phone's SMS/MMS in SMS mode), or the reviewer demo's sample
 * chats ([AppContainer.startDemo]). Each has its own conversations, translations and chat policy; the demo also has its
 * own database and usage ledger, so nothing done in it reaches the user's own. The AI access, settings and purchases
 * are the app's, shared by all.
 */
class Workspace(
    private val app: AppContainer,
    /** The reviewer demo: sample chats held in memory. */
    val demo: Boolean,
    val transport: Transport,
    val dao: TransmitDao,
    val contacts: ContactsRepository,
    val policy: ChatPolicy,
    val budget: BudgetManager,
    val tutor: Tutor,
    val translations: TranslationManager,
) {
    val messaging: Inbox get() = transport
    val sender: Outbox get() = transport
    val link: Link get() = transport
    val capabilities: Capabilities get() = transport.capabilities

    val context get() = app.context
    val scope get() = app.scope
    val settings get() = app.settings
    val ai get() = app.ai
    val access get() = app.access
    val purchases get() = app.purchases
    val incidents get() = app.incidents
    val notifier get() = app.notifier
    val smart get() = app.smart

    companion object {
        /**
         * A workspace of the user's own messages through [transport], on the app's database. Its translation
         * scheduler reads [transport] and runs on the app's scope.
         */
        fun live(app: AppContainer, transport: Transport): Workspace {
            val policy = ChatPolicy(app.dao, transport, app.contacts)
            val budget = BudgetManager(app.dao, policy)
            val tutor = Tutor(app.ai, app.settings, budget, app.dao, app.access)
            val translations = TranslationManager(app.dao, tutor, policy, transport, app.settings, app.access, app.scope)
            return Workspace(app, demo = false, transport, app.dao, app.contacts, policy, budget, tutor, translations)
        }
    }
}
