package app.transmit.data

import app.transmit.messaging.PhoneNumbers

/** A phone number in the address book and the contact it's saved under. */
internal data class SavedNumber(val contactId: Long, val lookupKey: String?, val name: String?, val number: String, val photo: String?)

/**
 * The contacts a number is saved under, in a fixed order: one person's number can be saved under another's name too,
 * and whichever the address book listed first used to name the chat, so it changed from one screen to the next.
 */
internal class NumberOwners private constructor(private val contacts: List<SavedNumber>) {
    /** The contact opened for the number. */
    val first: SavedNumber get() = contacts.first()

    /** Each different name, so the same person saved twice counts once. Empty when the contact has none. */
    val names: List<String> = contacts.mapNotNull { c -> c.name?.trim()?.takeIf { it.isNotEmpty() } }.distinctBy { it.lowercase() }

    /** A photo only while there's no doubt whose number it is. */
    val photo: String? = if (names.size > 1) null else contacts.firstNotNullOfOrNull { it.photo }

    companion object {
        /**
         * Who [address] belongs to among [matches], the rows the address book matched to it in any order; null when
         * there are none. Those with the same number count over those that only end alike (saved without an area code).
         */
        fun of(address: String, matches: List<SavedNumber>): NumberOwners? {
            val same = matches.filter { PhoneNumbers.same(it.number, address) }.ifEmpty { matches }
            if (same.isEmpty()) return null
            return NumberOwners(same.sortedWith(compareBy({ it.name.orEmpty().trim().lowercase() }, { it.contactId })).distinctBy { it.contactId })
        }

        /** "Ann", "Ann or Ben", "Ann, Ben or Cal". */
        fun label(names: List<String>): String? = when (names.size) {
            0 -> null
            1 -> names.single()
            else -> names.dropLast(1).joinToString(", ") + " or " + names.last()
        }
    }
}
