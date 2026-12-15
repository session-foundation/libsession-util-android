package network.loki.messenger.libsession_util.pro

import androidx.annotation.Keep
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Duration
import java.time.Instant

/**
 * Kotlin mirrors of the `session::pro_backend` response structs. libsession-util owns request
 * construction and response parsing (the single source of truth for the wire shape); these types are
 * what the glue hands the app so it never re-parses the wire itself.
 *
 * These are the app-facing shapes: dates are [Instant], intervals are [Duration], and opaque codes
 * (plan/provider/status) stay [String] slugs — no magic-int constants. Because the JNI boundary can
 * only marshal primitives, each type keeps a `@Keep` secondary constructor taking the raw epoch
 * integers (the shape the C++ builds via `NewObject`); it converts once — here at the glue boundary —
 * into the typed primary constructor, mapping the `0` "unset" sentinel to null. The types are
 * `@Serializable` so the app can persist them directly (e.g. its SQLite pro-status cache).
 */

/** Epoch **seconds** as an [Instant], or null when unset (`0`). */
private fun Long.secondsToInstantOrNull(): Instant? =
    if (this == 0L) null else Instant.ofEpochSecond(this)

/** Epoch **milliseconds** as an [Instant], or null when unset (`0`). */
private fun Long.msToInstantOrNull(): Instant? =
    if (this == 0L) null else Instant.ofEpochMilli(this)

/** Serializes an [Instant] as epoch-millis, for the app's local persistence of these types. */
private object InstantAsEpochMillisSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeLong(value.toEpochMilli())
    override fun deserialize(decoder: Decoder): Instant = Instant.ofEpochMilli(decoder.decodeLong())
}

/** Serializes a [Duration] as whole seconds. */
private object DurationAsSecondsSerializer : KSerializer<Duration> {
    override val descriptor = PrimitiveSerialDescriptor("Duration", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Duration) = encoder.encodeLong(value.seconds)
    override fun deserialize(decoder: Decoder): Duration = Duration.ofSeconds(decoder.decodeLong())
}

/** Route + content-type + body for a request to POST to the Pro backend (from the `*Request` builders). */
@Keep
data class ProRequest(
    val endpoint: String,
    val contentType: String,   // relay verbatim as the Content-Type header; don't assume a format
    val body: String,
)

/**
 * The Pro URL registry — the `url_pro_*` fields of libsession's `SESSION_PROTOCOL_STRINGS`.
 *
 * Not per-provider and not translation data: these are identical for every user, which is why
 * libsession owns them. Exposed as one object rather than eight calls, matching [ProviderUrls].
 *
 * Note [privacyPolicy] and [termsOfService] are the **Pro** documents (`url_pro_*`), not Session's
 * general ones — the registry carries both pairs and they are different pages.
 */
@Keep
data class ProUrls(
    val accessNotFound: String,
    val faq: String,
    val page: String,
    val privacyPolicy: String,
    val roadmap: String,
    val support: String,
    val termsOfService: String,
    val upgrade: String,
)

/** Per-provider support/management URLs — libsession is the source of truth for these. */
@Keep
data class ProviderUrls(
    val refundPlatformUrl: String,
    val refundSupportUrl: String,
    val refundStatusUrl: String,
    val updateSubscriptionUrl: String,
    val cancelSubscriptionUrl: String,
)

/**
 * Outcome category for a Pro backend response (§5). CLOSED set: [Ok] = success (payload fields
 * set); [Fail] = rejected on client input / a precondition; [Error] = backend fault (the same request
 * may succeed later, i.e. retryable). Ordinals match the C `SESSION_PRO_BACKEND_RESPONSE_STATUS` enum.
 */
@Serializable
enum class ProResponseStatus { Ok, Fail, Error }

/**
 * Common response header (§5). Check [isSuccess] first.
 *
 * On non-[ProResponseStatus.Ok]: [errorCode] is a stable machine-readable slug (spec §5.1) — map known
 * ones to a localized (Crowdin) string; an unknown slug is forward-compatible (falls through). [error] is
 * an English diagnostic — NOT user-facing text; show it only when the slug has no i18n entry at all, and
 * it's always safe to log. Both are null on success.
 */
@Serializable
@Keep
data class ProResponseHeader(
    val status: ProResponseStatus,
    val errorCode: String?,
    val error: String?,
) {
    val isSuccess: Boolean get() = status == ProResponseStatus.Ok

    /** JNI-facing constructor: status as the C enum ordinal, nullable slug + diagnostic. */
    @Keep
    constructor(statusOrdinal: Int, errorCode: String?, error: String?) : this(
        status = ProResponseStatus.values().getOrElse(statusOrdinal) { ProResponseStatus.Error },
        errorCode = errorCode,
        error = error,
    )
}

/** Common interface for the parsed Pro backend responses; check [header] before reading the data. */
interface ProResponse {
    val header: ProResponseHeader
}

/** Response to generate-proof: carries the freshly-issued proof (null on error). */
@Keep
data class ProProofResponse(
    override val header: ProResponseHeader,
    val proof: ProProof?,
    /**
     * Advisory account (subscription) expiry — the payment-due date, with coverage running
     * [accountGracePeriod] past it; set on a successful proof and on a `subscription_expired` failure
     * (a past value), null otherwise.
     * Distinct from [proof]'s own clamped expiry; use for the "Pro until X" display and to refresh
     * the cached access expiry, never for entitlement gating.
     */
    val accountExpiry: Instant?,
    /**
     * How much longer the account is served past [accountExpiry], so coverage ends at
     * `accountExpiry + accountGracePeriod`. Do NOT subtract it from the expiry.
     *
     * ⚠️ **Only meaningful on a SUCCESSFUL proof.** Core's parser returns on the failure path before
     * filling this, so on every non-OK outcome it holds a struct default of zero — and nothing here
     * can tell you that: there is no presence flag and the type is not nullable. **Read it inside a
     * success branch or not at all.**
     *
     * Not nullable because core no longer models the absent case, so a nullable type would be a lie
     * that invites `?: Duration.ZERO` — and zero is not inert, since writing it can clear the config
     * key. The protection moved from the type to the call site's placement; it did not disappear.
     */
    val accountGracePeriod: Duration,
    /**
     * Whether the subscription behind [accountExpiry] renews itself.
     *
     * ⚠️ **Only meaningful on a SUCCESSFUL proof** — same as [accountGracePeriod], and worse here,
     * because the default is `false` and writing `false` into the presence-only config key **ERASES**
     * it. On `subscription_expired`/`not_subscribed`/`revoked` that erasure is truthful; on a protocol
     * error or transport failure it would wipe a flag `get_pro_status` had correctly learned, from a
     * response that said nothing about the account.
     *
     * Not nullable because core no longer models absence — but absence did not go away, it collapsed
     * into an indistinguishable value. **Read it inside a success branch or not at all.**
     */
    val accountAutoRenewing: Boolean,
) : ProResponse {
    /**
     * Raw-epoch constructor used by the JNI layer (see the file header).
     *
     * [accountExpirySeconds] keeps the 0-means-absent sentinel because that field genuinely is absent
     * on some outcomes; the other two are always populated on success, so they cross as plain values.
     * That asymmetry is real rather than an oversight — see each property.
     */
    @Keep
    constructor(
        header: ProResponseHeader,
        proof: ProProof?,
        accountExpirySeconds: Long,
        accountGracePeriodSeconds: Long,
        accountAutoRenewing: Boolean,
    ) : this(
        header = header,
        proof = proof,
        accountExpiry = accountExpirySeconds.secondsToInstantOrNull(),
        accountGracePeriod = Duration.ofSeconds(accountGracePeriodSeconds),
        accountAutoRenewing = accountAutoRenewing,
    )
}

/** One payment/subscription record from get-pro-status or get-payment-details. */
@Serializable
@Keep
data class ProPaymentItem(
    val status: String,            // opaque per-payment status slug: redeemed/expired/revoked
    val planCount: Int,            // parsed billing-period count; >= 1 for periodic units, 0 for "lifetime"
    val planUnit: String,          // parsed unit name: second/day/week/month/year/lifetime (never canonicalized)
    val paymentProvider: String,   // provider slug, e.g. "google_play"
    val autoRenewing: Boolean,
    @Serializable(with = InstantAsEpochMillisSerializer::class)
    val purchased: Instant,                  // provider purchase instant; always set
    @Serializable(with = InstantAsEpochMillisSerializer::class)
    val expiry: Instant?,                    // access expiry for this payment; null if not activated
    @Serializable(with = DurationAsSecondsSerializer::class)
    // PAYMENT-level grace: what the store declared about THIS transaction. NOT the same quantity as
    // GetProStatusResponse.gracePeriod, and notably not gated on auto-renewing — a cancelled
    // subscriber can keep a multi-day value here. For coverage questions use the account-level field.
    val gracePeriod: Duration,
    @Serializable(with = InstantAsEpochMillisSerializer::class)
    val platformRefundExpiry: Instant?,      // deadline for a platform ("quick") refund; null if n/a
    @Serializable(with = InstantAsEpochMillisSerializer::class)
    val revoked: Instant?,                   // when revoked; null if not revoked
    val paymentId: String,         // opaque; confidential
) {
    /** Raw-epoch constructor used by the JNI layer (see the file header); converts to the typed fields. */
    @Keep
    constructor(
        status: String,
        planCount: Int,
        planUnit: String,
        paymentProvider: String,
        autoRenewing: Boolean,
        purchasedUnixTsMs: Long,
        expiryUnixTs: Long,
        gracePeriodDurationSeconds: Long,
        platformRefundExpiryUnixTs: Long,
        revokedUnixTsMs: Long,
        paymentId: String,
    ) : this(
        status = status,
        planCount = planCount,
        planUnit = planUnit,
        paymentProvider = paymentProvider,
        autoRenewing = autoRenewing,
        purchased = Instant.ofEpochMilli(purchasedUnixTsMs),
        expiry = expiryUnixTs.secondsToInstantOrNull(),
        gracePeriod = Duration.ofSeconds(gracePeriodDurationSeconds),
        platformRefundExpiry = platformRefundExpiryUnixTs.secondsToInstantOrNull(),
        revoked = revokedUnixTsMs.msToInstantOrNull(),
        paymentId = paymentId,
    )
}

/**
 * Response to get-pro-status (endpoint `get_pro_status`, §3.4 — the "am I Pro?" read).
 * Carries the account status plus its single most-recent payment; the full payment history comes
 * from [BackendRequests.buildGetPaymentDetailsRequest].
 */
@Serializable
@Keep
data class GetProStatusResponse(
    override val header: ProResponseHeader,
    val userStatus: String,        // opaque account-status slug: never/active/expired
    val latestPayment: ProPaymentItem?,      // the single most-recent payment, or null when none
    val autoRenewing: Boolean,
    @Serializable(with = InstantAsEpochMillisSerializer::class)
    val expiry: Instant?,                    // the payment-due date; null if never subscribed
    // ACCOUNT-level grace: how much longer we are served past [expiry], so coverage ends at
    // `expiry + gracePeriod`. This is the field a client wants for coverage questions — see the
    // warning on ProPaymentItem.gracePeriod, which shares the name and answers a different question.
    @Serializable(with = DurationAsSecondsSerializer::class)
    val gracePeriod: Duration,
) : ProResponse {
    /** Raw-epoch constructor used by the JNI layer (see the file header); converts to the typed fields. */
    @Keep
    constructor(
        header: ProResponseHeader,
        userStatus: String,
        hasLatestPayment: Boolean,
        latestPayment: ProPaymentItem?,
        autoRenewing: Boolean,
        expiryUnixTs: Long,
        gracePeriodDurationSeconds: Long,
    ) : this(
        header = header,
        userStatus = userStatus,
        latestPayment = if (hasLatestPayment) latestPayment else null,
        autoRenewing = autoRenewing,
        expiry = expiryUnixTs.secondsToInstantOrNull(),
        gracePeriod = Duration.ofSeconds(gracePeriodDurationSeconds),
    )
}

/**
 * Response to get-payment-details: one page of the account's payment history, newest first.
 */
@Keep
data class GetPaymentDetailsResponse(
    override val header: ProResponseHeader,
    val items: List<ProPaymentItem>,
    /** The number of payments the backend holds for the account, which can exceed [items]'s size. */
    val paymentsTotal: Long,
    /**
     * The cursor to pass as `before` for the next, older page, or null when there are no more pages.
     * It is an opaque token that the backend rejects if altered, so pass it back exactly as received.
     */
    val nextCursor: String?,
) : ProResponse

/** One revocation-list entry. */
@Keep
data class ProRevocationItem(
    val revocationTagHex: String,  // 32-byte opaque tag, hex
    val effectiveUnixTs: Long,     // seconds; revoked only once client clock >= this
) {
    /** The revocation only takes effect once the client clock reaches this instant. */
    val effective: Instant get() = Instant.ofEpochSecond(effectiveUnixTs)
}

/** Response to get-revocations. */
@Keep
data class GetProRevocationsResponse(
    override val header: ProResponseHeader,
    val ticket: Long,
    val retryInSeconds: Long,
    val retainForSeconds: Long,
    val items: List<ProRevocationItem>,
) : ProResponse

