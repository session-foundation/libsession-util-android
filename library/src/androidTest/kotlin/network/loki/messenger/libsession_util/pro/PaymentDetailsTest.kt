package network.loki.messenger.libsession_util.pro

import androidx.test.ext.junit.runners.AndroidJUnit4
import network.loki.messenger.libsession_util.ED25519
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class PaymentDetailsTest {

    // The master key and signed messages are libsession's own known-answer vectors for
    // get_payment_details: a key from a seed of 32 0x01 bytes, ts 1700000000 and limit 10.
    private val master = ED25519.generate(ByteArray(32) { 0x01 })
    private val nowSeconds = 1_700_000_000L

    private val newestPageMessageHex =
        "50726f47657450617944657461696c738a88e3dd7409f195fd52db2d3cba5d72ca6709bf1d94121bf37488" +
            "01b40f6f5c3137303030303030303000313000"
    private val cursorPageMessageHex =
        "50726f47657450617944657461696c738a88e3dd7409f195fd52db2d3cba5d72ca6709bf1d94121bf37488" +
            "01b40f6f5c3137303030303030303000313000306131623263336434653566"

    private fun String.hexToBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun assertSignedOver(request: ProRequest, messageHex: String) {
        assertEquals("get_payment_details", request.endpoint)
        assertEquals("application/json", request.contentType)
        val signature = JSONObject(request.body).getString("master_sig").hexToBytes()
        assertTrue(ED25519.verify(master.pubKey.data, messageHex.hexToBytes(), signature))
    }

    @Test
    fun newestPageRequestIsSignedAsLibsessionSignsIt() {
        val request = BackendRequests.buildGetPaymentDetailsRequest(
            master.secretKey.data, nowSeconds, limit = 10, before = null,
        )
        assertSignedOver(request, newestPageMessageHex)
    }

    @Test
    fun cursorPageRequestIsSignedAsLibsessionSignsIt() {
        val request = BackendRequests.buildGetPaymentDetailsRequest(
            master.secretKey.data, nowSeconds, limit = 10, before = "0a1b2c3d4e5f",
        )
        assertSignedOver(request, cursorPageMessageHex)
    }

    @Test
    fun negativeLimitThrows() {
        assertThrows(RuntimeException::class.java) {
            BackendRequests.buildGetPaymentDetailsRequest(
                master.secretKey.data, nowSeconds, limit = -1, before = null,
            )
        }
    }

    private fun page(nextCursor: String?) = """
        {"status": "ok", "result": {
            "payments_total": 3,
            "next_cursor": ${if (nextCursor == null) "null" else "\"$nextCursor\""},
            "items": [{
                "status": "redeemed",
                "plan": "1m",
                "payment_provider": "google_play",
                "auto_renewing": true,
                "purchased_ts": 1699996400.5,
                "expiry_ts": 1700000000,
                "grace_period_duration": 1001,
                "platform_refund_expiry_ts": 1700000001,
                "revoked_ts": 1700003600.75,
                "payment_id": "opaque-payment-id"
            }]
        }}
    """.trimIndent()

    @Test
    fun parsesAPageWithACursor() {
        val response = BackendRequests.parsePaymentDetailsResponse(page("opaque-cursor-token"))

        assertTrue(response.header.isSuccess)
        assertEquals(3L, response.paymentsTotal)
        assertEquals("opaque-cursor-token", response.nextCursor)
        assertEquals(
            listOf(
                ProPaymentItem(
                    status = "redeemed",
                    planCount = 1,
                    planUnit = "month",
                    paymentProvider = "google_play",
                    autoRenewing = true,
                    purchased = Instant.ofEpochMilli(1_699_996_400_500L),
                    expiry = Instant.ofEpochSecond(1_700_000_000L),
                    gracePeriod = Duration.ofSeconds(1001),
                    platformRefundExpiry = Instant.ofEpochSecond(1_700_000_001L),
                    revoked = Instant.ofEpochMilli(1_700_003_600_750L),
                    paymentId = "opaque-payment-id",
                )
            ),
            response.items,
        )
    }

    @Test
    fun parsesTheLastPageWithANullCursor() {
        val response = BackendRequests.parsePaymentDetailsResponse(page(null))

        assertTrue(response.header.isSuccess)
        assertEquals(1, response.items.size)
        assertNull(response.nextCursor)
    }

    @Test
    fun parsesABackendFailure() {
        val response = BackendRequests.parsePaymentDetailsResponse(
            """{"status": "fail", "error_code": "invalid_cursor", "error": "Cursor rejected"}"""
        )

        assertEquals(ProResponseStatus.Fail, response.header.status)
        assertEquals("invalid_cursor", response.header.errorCode)
        assertTrue(response.items.isEmpty())
        assertNull(response.nextCursor)
    }

    @Test
    fun malformedReplyThrows() {
        assertThrows(RuntimeException::class.java) {
            BackendRequests.parsePaymentDetailsResponse("""{"status": "ok", "result": {}}""")
        }
    }
}
