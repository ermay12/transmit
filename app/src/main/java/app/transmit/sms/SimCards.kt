package app.transmit.sms

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.CarrierConfigManager
import android.telephony.SmsManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import app.transmit.messaging.PhoneNumbers

/**
 * The phone's SIMs: which one sends ([smsManager]), their names for a dual-SIM phone ([label]), the user's own numbers
 * (left out of group MMS recipients) and each carrier's MMS limits. READ_PHONE_STATE and READ_SMS come with the SMS
 * role; without them this answers with defaults rather than throwing.
 */
class SimCards(private val context: Context) {
    private val subscriptions get() = context.getSystemService(SubscriptionManager::class.java)

    private fun granted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The SIM Android sends SMS from by default, else the first active one; -1 when there's none. */
    fun defaultSmsSubId(): Int {
        val id = SubscriptionManager.getDefaultSmsSubscriptionId()
        if (id != SubscriptionManager.INVALID_SUBSCRIPTION_ID) return id
        return active().firstOrNull()?.subscriptionId ?: SubscriptionManager.getDefaultSubscriptionId()
    }

    /** [subId] when that SIM is still in the phone (a conversation keeps the SIM it last used), else the default. */
    fun sendingSubId(preferred: Int?): Int {
        if (preferred != null && preferred >= 0) {
            val subs = active()
            if (subs.isEmpty() || subs.any { it.subscriptionId == preferred }) return preferred
        }
        return defaultSmsSubId()
    }

    fun smsManager(subId: Int): SmsManager {
        val base = context.getSystemService(SmsManager::class.java)
        return if (subId >= 0) base.createForSubscriptionId(subId) else base
    }

    @SuppressLint("MissingPermission")
    fun active(): List<SubscriptionInfo> {
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return emptyList()
        return runCatching { subscriptions?.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())
    }

    /** The SIM's name ("Carrier (SIM 2)") where the phone has more than one; null otherwise. */
    fun label(subId: Int): String? {
        val subs = active()
        if (subs.size < 2) return null
        return subs.firstOrNull { it.subscriptionId == subId }?.let { "${it.displayName} (SIM ${it.simSlotIndex + 1})" }
    }

    private val prefs by lazy { context.getSharedPreferences("sms_sims", Context.MODE_PRIVATE) }

    @Volatile private var reportedCache: Pair<Long, Map<Int, String>>? = null

    /** Each SIM's number as it reports it, read again after a minute. */
    private fun reported(): Map<Int, String> {
        reportedCache?.let { (at, numbers) -> if (System.currentTimeMillis() - at < 60_000) return numbers }
        val numbers = reportedNumbers()
        reportedCache = System.currentTimeMillis() to numbers
        return numbers
    }

    /**
     * The user's own numbers: what the SIMs report, and for a SIM that reports none, the number learned from MMS
     * ([learnOwnNumber], [OwnNumbers.combine]).
     */
    fun ownNumbers(): Set<String> = OwnNumbers.combine(reported(), learnedNumbers())

    /** Numbers learned from MMS, by SIM ([OwnNumbers.UNKNOWN_SIM] when the MMS didn't say). */
    fun learnedNumbers(): Map<Int, String> = synchronized(this) {
        prefs.all.mapNotNull { (k, v) ->
            val sim = k.removePrefix(KEY_LEARNED_SIM).takeIf { k.startsWith(KEY_LEARNED_SIM) }?.toIntOrNull() ?: return@mapNotNull null
            (v as? String)?.let { sim to it }
        }.toMap()
    }

    /**
     * Remembers [number] as the user's own on SIM [subId]: the sole "To" of a one-to-one MMS, or the odd one out of a
     * group's. It replaces what was learned for that SIM before. Not for a SIM that reports its own number.
     */
    fun learnOwnNumber(number: String, subId: Int) {
        if (number.isBlank() || number == INSERT_ADDRESS_TOKEN) return
        val sim = if (subId >= 0) subId else OwnNumbers.UNKNOWN_SIM
        if (!OwnNumbers.learnsFor(sim, reported())) return
        synchronized(this) {
            if (prefs.getString(KEY_LEARNED_SIM + sim, null)?.let { PhoneNumbers.same(it, number) } == true) return
            prefs.edit().remove(KEY_LEARNED_OLD).putString(KEY_LEARNED_SIM + sim, number).apply()
        }
        Log.i(TAG, "Own number learned from MMS") // never the number
    }

    /** Drops the learned numbers that turned out to be someone else's ([OwnNumbers.revise]). */
    fun reviseLearned(stillMine: (String) -> Boolean) {
        synchronized(this) {
            val learned = learnedNumbers()
            val kept = OwnNumbers.revise(learned, stillMine)
            if (kept.size == learned.size) return
            prefs.edit().apply { (learned.keys - kept.keys).forEach { remove(KEY_LEARNED_SIM + it) } }.apply()
        }
        Log.i(TAG, "A learned own number was someone else's; forgotten") // never the number
    }

    /**
     * Each SIM's number as the phone knows it, so the user is never listed among a group's people (which would also
     * fork the group into a second thread). `getLine1Number`, else the subscription's number: both answer the default
     * SMS app, which Android lets read the number (it holds READ_SMS and the WRITE_SMS app op).
     *
     * Not `SubscriptionManager.getPhoneNumber`, which would also ask the carrier and IMS: it insists on
     * READ_PHONE_NUMBERS, and the SMS role doesn't grant that (both checked on Android 16, 2026-12-05), so the manifest
     * leaves it out. Many SIMs don't carry their number at all; then it's learned from MMS instead ([learnOwnNumber]).
     */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission", "HardwareIds")
    private fun reportedNumbers(): Map<Int, String> {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val subs = active()
        val ids = subs.map { it.subscriptionId }.ifEmpty { listOf(SubscriptionManager.getDefaultSubscriptionId()) }
        val sources = ArrayList<String>()
        val numbers = ids.mapNotNull { id ->
            val number = runCatching { telephony?.let { t -> (if (id >= 0) t.createForSubscriptionId(id) else t).line1Number } }
                .getOrNull()?.takeIf { it.isNotBlank() }?.also { sources += "line1" }
                ?: subs.firstOrNull { it.subscriptionId == id }?.number?.takeIf { it.isNotBlank() }?.also { sources += "subscription" }
            number?.let { (if (id >= 0) id else OwnNumbers.UNKNOWN_SIM) to it }
        }.toMap()
        // Which source answered, never the number.
        Log.i(TAG, "Own numbers: ${numbers.size} of ${ids.size} SIMs (${sources.joinToString().ifEmpty { "none" }})")
        return numbers
    }

    /** The carrier's MMS limits for [subId]. */
    fun mmsLimits(subId: Int): MmsLimits {
        val values = runCatching { smsManager(subId).carrierConfigValues }.getOrNull()
        val config = runCatching {
            context.getSystemService(CarrierConfigManager::class.java)?.getConfigForSubId(subId)
        }.getOrNull()
        return MmsLimits(
            maxBytes = (values?.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, DEFAULT_MAX_BYTES) ?: DEFAULT_MAX_BYTES)
                .let { if (it <= 0) DEFAULT_MAX_BYTES else it }.coerceIn(MIN_MAX_BYTES, MAX_MAX_BYTES),
            recipientLimit = (values?.getInt(SmsManager.MMS_CONFIG_RECIPIENT_LIMIT, Int.MAX_VALUE) ?: Int.MAX_VALUE)
                .let { if (it <= 0) Int.MAX_VALUE else it },
            groupMms = values?.getBoolean(SmsManager.MMS_CONFIG_GROUP_MMS_ENABLED, true) ?: true,
            multipartSms = values?.getBoolean(SmsManager.MMS_CONFIG_MULTIPART_SMS_ENABLED, true) ?: true,
            smsToMmsAfterParts = (values?.getInt(SmsManager.MMS_CONFIG_SMS_TO_MMS_TEXT_THRESHOLD, -1) ?: -1)
                .let { if (it <= 0) Int.MAX_VALUE else it },
            mmsEnabled = config?.getBoolean(CarrierConfigManager.KEY_MMS_MMS_ENABLED_BOOL, true)
                ?: values?.getBoolean(SmsManager.MMS_CONFIG_MMS_ENABLED, true) ?: true,
        )
    }

    companion object {
        const val INSERT_ADDRESS_TOKEN = "insert-address-token"
        private const val TAG = "SimCards"
        /** Before 1.1.0 shipped, learned numbers were one set for all SIMs, kept forever. */
        private const val KEY_LEARNED_OLD = "learned_own_numbers"
        private const val KEY_LEARNED_SIM = "learned_own_number_sim_"
        /** When the carrier says nothing: a size every carrier takes. */
        private const val DEFAULT_MAX_BYTES = 300 * 1024
        private const val MIN_MAX_BYTES = 100 * 1024
        private const val MAX_MAX_BYTES = 5 * 1024 * 1024
    }
}

/** What a carrier allows in an MMS. */
data class MmsLimits(
    val maxBytes: Int = 300 * 1024,
    val recipientLimit: Int = Int.MAX_VALUE,
    /** Group texts go as one MMS to everyone. */
    val groupMms: Boolean = true,
    /** Long SMS go in parts; otherwise a long text goes as MMS. */
    val multipartSms: Boolean = true,
    /** An SMS of more parts than this goes as MMS instead. */
    val smsToMmsAfterParts: Int = Int.MAX_VALUE,
    val mmsEnabled: Boolean = true,
)
