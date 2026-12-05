package app.transmit.messaging

import java.util.Locale

/**
 * The stand-in addresses Google Messages writes into the phone's SMS/MMS store for RCS conversations that have no phone
 * number of their own (seen on a Pixel, Android 17, 2026-12-05):
 * - an RCS group is one recipient like `<id>==@rcs.google.com`; its messages' MMS addresses hold the people's numbers;
 * - a business (RBM) chat is `<id>@bot.rcs.google.com`, and its messages come from `<agent>@rbm.goog`.
 *
 * They're never shown as they are ([PhoneNumbers.format] names them), and nothing can be sent to them over SMS.
 * Ordinary email addresses (texts from an email-to-SMS gateway) aren't stand-ins and show as they are.
 */
object RcsAddresses {
    enum class Kind { GROUP, BUSINESS }

    /** Shown for a business chat whose agent id says nothing readable. */
    const val BUSINESS_LABEL = "Business chat"

    /** Shown for an RCS group's own address, wherever its people can't be shown instead. */
    const val GROUP_LABEL = "RCS group"

    fun kind(address: String): Kind? {
        val at = address.lastIndexOf('@')
        if (at <= 0) return null
        val domain = address.substring(at + 1).trim().lowercase(Locale.ROOT)
        return when {
            domain == GROUP_DOMAIN -> Kind.GROUP
            domain.endsWith(".$GROUP_DOMAIN") -> Kind.BUSINESS // bot.rcs.google.com
            domain == "goog" || domain.endsWith(".goog") -> Kind.BUSINESS // rbm.goog
            else -> null
        }
    }

    fun isStandIn(address: String) = kind(address) != null

    /**
     * A readable name from an RBM agent's address, `<name>_<8 random characters>_agent@rbm.goog` ("acme-bank_x1y2z3w4_agent"
     * gives "Acme Bank"); null when it doesn't follow that pattern.
     */
    fun businessName(address: String): String? {
        val at = address.lastIndexOf('@')
        if (at <= 0 || kind(address) != Kind.BUSINESS) return null
        val local = address.substring(0, at).removePrefix("sip:").lowercase(Locale.ROOT)
        val name = AGENT_ID.matchEntire(local)?.groupValues?.get(1) ?: return null
        val words = name.split('_', '-', '.').filter { it.isNotBlank() }
        if (words.isEmpty() || words.none { w -> w.any { it.isLetter() } }) return null
        return words.joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }
    }

    /** What a stand-in shows as: a business's name when it has one, else a neutral label. Null for any other address. */
    fun label(address: String): String? = when (kind(address)) {
        Kind.GROUP -> GROUP_LABEL
        Kind.BUSINESS -> businessName(address) ?: BUSINESS_LABEL
        null -> null
    }

    private const val GROUP_DOMAIN = "rcs.google.com"
    private val AGENT_ID = Regex("([a-z0-9][a-z0-9_.-]*?)_[a-z0-9]{8}_agent")
}
