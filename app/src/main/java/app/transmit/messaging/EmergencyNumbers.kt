package app.transmit.messaging

import android.content.Context
import android.telephony.TelephonyManager

/**
 * Emergency numbers (911, 112, …). A text to one is never held up by anything: not the plan, not translation (it goes
 * as typed, with no AI step first), and always as SMS, which is what emergency services take.
 */
object EmergencyNumbers {
    /** The numbers emergency services use almost everywhere; the phone's own list (the SIM's country) comes first. */
    private val WELL_KNOWN = setOf("911", "112", "999", "000", "110", "119")

    fun isEmergency(context: Context, address: String): Boolean {
        val digits = PhoneNumbers.normalize(address).trimStart('+')
        if (digits.isEmpty() || digits.length > 6 || digits.any { !it.isDigit() }) return false
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val answer = telephony?.let { runCatching { it.isEmergencyNumber(digits) }.getOrNull() }
        return answer ?: isWellKnown(digits)
    }

    /** Without the phone's list (no telephony), the common numbers. */
    fun isWellKnown(address: String): Boolean = PhoneNumbers.normalize(address).trimStart('+') in WELL_KNOWN
}
