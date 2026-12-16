package app.transmit.access

import app.transmit.ai.Effort
import app.transmit.ai.ProviderType
import app.transmit.data.AppSettings

/** The two subscriptions on Google Play. */
enum class Tier(val productId: String, val label: String) {
    STANDARD("transmit_monthly", "Transmit"),
    PLUS("transmit_plus", "Transmit Plus"),
    ;

    companion object {
        fun fromProductId(id: String?): Tier? = entries.firstOrNull { it.productId == id }
    }
}

/**
 * The free plan's week. Its allowance starts over each Monday at 00:00 UTC, when OpenRouter resets the key's weekly
 * limit by itself (`backend/API.md`).
 */
object FreeWeek {
    private const val DAY_MS = 86_400_000L
    private const val WEEK_MS = 7 * DAY_MS
    /** 1970-01-05, the first Monday after the epoch (a Thursday). */
    private const val FIRST_MONDAY = 4 * DAY_MS

    /** When the week [now] is in began. */
    fun start(now: Long): Long = now - Math.floorMod(now - FIRST_MONDAY, WEEK_MS)

    /** When the next one begins. */
    fun next(now: Long): Long = start(now) + WEEK_MS
}

/**
 * Where the app's AI comes from: the one source of truth for what AI the user can use and what they see of it.
 * The free plan and a subscription are "managed": the key is Transmit's, and none of the AI plumbing shows.
 */
sealed interface AiAccess {
    /** No AI set up: never turned on, or the free plan can't run on this device. */
    data object None : AiAccess

    /**
     * The free plan: what everyone has without a subscription, with no end date and an allowance per [FreeWeek]. People
     * on it aren't told so: it's simply the app, unless a week's allowance runs out.
     */
    data object Free : AiAccess

    /**
     * [renewsAt] is the end of the paid period when it renews automatically, and also when the allowance resets.
     * [inUseElsewhere]: another device holds the subscription's key; "Use it here" takes it back.
     * [pendingSwitch]: Plus moves to Transmit at the renewal; until then it's Plus, with Plus's allowance.
     * [periodEndsAt] is the end of the paid period whether or not it renews: a switch set now takes effect then.
     * [canceled]: the user turned renewal off in Google Play (the Worker's `state: "canceled"`); the AI keeps working
     * until [endsAt], and resubscribing in Play keeps the plan.
     */
    data class Subscribed(
        val tier: Tier,
        val renewsAt: Long?,
        val inUseElsewhere: Boolean = false,
        val pendingSwitch: PlanSwitch? = null,
        val periodEndsAt: Long? = renewsAt,
        val canceled: Boolean = false,
    ) : AiAccess {
        /** When a canceled subscription stops giving AI; null while it renews. */
        val endsAt: Long? get() = periodEndsAt.takeIf { canceled }
    }

    /** A subscription ended, and the free plan couldn't take over (a device Google Play doesn't certify, say). */
    data object Ended : AiAccess

    /** The user's own key and provider. */
    data object Byok : AiAccess

    val isManaged get() = this is Free || this is Subscribed

    val canUseAi get() = isManaged || this is Byok

    /** Whether provider, model, cost and dollar budgets may show. Only BYOK users pay for their own AI. */
    val showsAiDetails get() = this is Byok

    /** When the managed allowance starts over: a subscription's renewal, or the free plan's next week. */
    fun resetsAt(now: Long = System.currentTimeMillis()): Long? = when (this) {
        is Subscribed -> renewsAt
        Free -> FreeWeek.next(now)
        else -> null
    }

    /** For noticing transitions across launches. */
    val kind: String
        get() = when (this) {
            None -> "NONE"
            Free -> "FREE"
            is Subscribed -> "SUBSCRIBED"
            Ended -> "ENDED"
            Byok -> "BYOK"
        }
}

/** Fixed AI settings for the free plan and subscriptions. None of this is shown to the people on them. */
object ManagedAi {
    const val MODEL = "google/gemma-4-31b-it"
    const val CONTEXT_MESSAGES = 8
    /** The `provider` column of managed calls in the usage ledger, which BYOK budgets leave out. */
    const val LEDGER_PROVIDER = "MANAGED"
}

/**
 * The settings AI calls run with. In managed modes: OpenRouter, the managed model at effort Auto, and the managed
 * context count, whatever the user set for their own key.
 */
fun AppSettings.forAccess(access: AiAccess?): AppSettings =
    if (access?.isManaged != true) {
        this
    } else {
        copy(
            provider = ProviderType.OPENROUTER,
            translateModel = ManagedAi.MODEL,
            tutorModel = ManagedAi.MODEL,
            translateEffort = Effort.DEFAULT,
            tutorEffort = Effort.DEFAULT,
            customBaseUrl = "",
            contextMessages = ManagedAi.CONTEXT_MESSAGES,
            priceOverrides = emptyMap(),
        )
    }
