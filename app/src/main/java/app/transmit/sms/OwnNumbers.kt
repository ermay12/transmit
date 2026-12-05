package app.transmit.sms

import app.transmit.messaging.PhoneNumbers

/**
 * The rules for the user's own numbers ([SimCards]), which are left out of a group MMS's people. A SIM's own report
 * (line1) wins; a number learned from MMS ([SmsMapping.others]) stands in only for a SIM that reports none, and only
 * while nothing says it's someone else's. A wrong one would drop a friend from their group chats, so it's revised:
 * replaced by the next one learned for that SIM, and dropped once it turns out to be a contact's, the person of a 1:1
 * conversation, or the sender of a text.
 */
internal object OwnNumbers {
    /** The SIM's id when the store doesn't say which SIM a message came on. */
    const val UNKNOWN_SIM = -1

    /**
     * The user's numbers: each SIM's [reported] number, and [learned] ones for SIMs that report none. A number learned
     * without its SIM ([UNKNOWN_SIM]) counts only when no SIM reports one.
     */
    fun combine(reported: Map<Int, String>, learned: Map<Int, String>): Set<String> {
        val fill = learned.filter { (sim, _) -> if (sim == UNKNOWN_SIM) reported.isEmpty() else sim !in reported }
        return (reported.values + fill.values).filter { it.isNotBlank() }.toSet()
    }

    /** Whether a number may be learned for SIM [subId]: not when the SIM reports its own ([reported]). */
    fun learnsFor(subId: Int, reported: Map<Int, String>): Boolean =
        if (subId == UNKNOWN_SIM) reported.isEmpty() else subId !in reported

    /**
     * Whether [number] could be the user's: never a contact ([isContact]) or the one other person of a 1:1
     * conversation the phone has ([existing], each a set of [PhoneNumbers.matchKey]s).
     */
    fun learnable(number: String, isContact: (String) -> Boolean, existing: List<Set<String>>): Boolean {
        if (number.isBlank() || number == SimCards.INSERT_ADDRESS_TOKEN) return false
        val key = PhoneNumbers.matchKey(number)
        if (existing.any { it.size == 1 && key in it }) return false
        return !isContact(number)
    }

    /** [learned] without the numbers that turned out to be someone else's ([stillMine] says no). */
    fun revise(learned: Map<Int, String>, stillMine: (String) -> Boolean): Map<Int, String> = learned.filterValues(stillMine)
}
