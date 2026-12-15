package network.loki.messenger.libsession_util.pro

import network.loki.messenger.libsession_util.LibSessionUtilCApi

/**
 * Session Pro backend request builders + response parsers. libsession-util owns the wire format on
 * both sides — the single source of truth — so the app never builds or parses the JSON itself: each
 * `build*Request` signs internally and returns a [ProRequest] (endpoint + body) to POST, and each
 * `parse*Response` turns the raw reply JSON into a typed struct (check `header.errors` first).
 */
object BackendRequests : LibSessionUtilCApi() {
    // Canonical provider code slugs; must match libsession's
    // SESSION_PRO_BACKEND_PAYMENT_PROVIDER_CODE_* constants (opaque wire codes).
    const val PAYMENT_PROVIDER_GOOGLE_PLAY: String = "google_play"
    const val PAYMENT_PROVIDER_APP_STORE: String = "app_store"
    const val PAYMENT_PROVIDER_STF: String = "stf"

    // --- Request builders (sign internally; return endpoint + JSON body) ---

    external fun buildGenerateProProofRequest(
        masterPrivateKey: ByteArray,
        rotatingPrivateKey: ByteArray,
        nowSeconds: Long,
    ): ProRequest

    external fun buildGetProStatusRequest(
        masterPrivateKey: ByteArray,
        nowSeconds: Long,
    ): ProRequest

    /**
     * Builds a request for one page of the master key's payment history, newest first.
     *
     * [limit] is the most payments the page may hold; the backend may return fewer. Pass a null
     * [before] for the newest page, or a previous page's [GetPaymentDetailsResponse.nextCursor] to
     * continue from where it ended. Throws if [limit] is negative or the key is the wrong size.
     */
    external fun buildGetPaymentDetailsRequest(
        masterPrivateKey: ByteArray,
        nowSeconds: Long,
        limit: Int,
        before: String?,
    ): ProRequest

    external fun buildRevocationsRequest(ticket: Long): ProRequest

    // --- Response parsers (typed structs; check header.errors first) ---

    external fun parseProProofResponse(json: String): ProProofResponse
    external fun parseProStatusResponse(json: String): GetProStatusResponse
    external fun parsePaymentDetailsResponse(json: String): GetPaymentDetailsResponse
    external fun parseRevocationsResponse(json: String): GetProRevocationsResponse

    // --- Provider URLs (libsession is the source of truth; null if none, e.g. stf/unknown) ---

    external fun providerUrls(providerCode: String): ProviderUrls?

    /**
     * The Pro URL registry. Identical for every user and owned by libsession, so read this rather than
     * copying the values — a client-side copy of a libsession constant is a value that can silently
     * drift from the one the other clients use.
     */
    external fun proUrls(): ProUrls

    /**
     * The purchasable payment-provider slugs to surface to users (single source of truth in libsession;
     * excludes non-purchasable providers like `stf`). Order is not significant — the client
     * applies its own ordering and skips slugs it has no display translation for.
     */
    external fun visiblePlatforms(): Array<String>

    // --- Backend identity (single source of truth in libsession; read these, don't hard-code) ---

    /** The Session Pro backend base URL (overridable prod/default), e.g. "https://pro.session.codes". */
    external fun proBackendUrl(): String

    /** The Session Pro backend Ed25519 signing pubkey, hex (64 chars). */
    external fun proBackendPubKeyHex(): String
}
