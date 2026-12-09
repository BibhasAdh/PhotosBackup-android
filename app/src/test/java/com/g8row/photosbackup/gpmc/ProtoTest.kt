package com.g8row.photosbackup.gpmc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProtoTest {
    @Test
    fun varintEncodesKnownValues() {
        assertArrayEquals(byteArrayOf(0), Proto.varint(0))
        assertArrayEquals(byteArrayOf(0x96.toByte(), 0x01), Proto.varint(150))
        assertArrayEquals(byteArrayOf(0xAC.toByte(), 0x02), Proto.varint(300))
    }

    @Test
    fun intAndStringFieldsUseTheRightTags() {
        assertArrayEquals(byteArrayOf(0x08, 0x96.toByte(), 0x01), Proto.int(1, 150))
        assertArrayEquals(byteArrayOf(0x12, 0x02, 'h'.code.toByte(), 'i'.code.toByte()), Proto.string(2, "hi"))
    }

    @Test
    fun readsNestedStrings() {
        val inner = Proto.string(2, "media-key")
        val outer = Proto.bytes(1, Proto.bytes(2, inner))
        assertEquals("media-key", Proto.stringAt(listOf(1, 2, 2), outer))
        assertNull(Proto.stringAt(listOf(1, 9), outer))
    }

    @Test
    fun readsVarintsThatFieldsSkips() {
        val data = Proto.int(1, 7) + Proto.string(2, "x")
        assertEquals(7L, Proto.number(1, data))
        assertNull(Proto.number(3, data))
        assertEquals(listOf("x"), Proto.fields(data)[2]?.map { String(it) })
        assertNull(Proto.fields(data)[1])
    }

    @Test
    fun rejectsTruncatedAndOversizedLengths() {
        for (bad in listOf(byteArrayOf(0x0A, 0x05, 0x01), byteArrayOf(0x08), byteArrayOf(0x0A, 0xFF.toByte()))) {
            try {
                Proto.fields(bad)
                fail("expected a malformed body to throw")
            } catch (_: ProtoException) {
            }
        }
    }

    @Test
    fun rejectsFieldZero() {
        try {
            Proto.fields(byteArrayOf(0x00, 0x01))
            fail("field 0 is not valid")
        } catch (_: ProtoException) {
        }
    }

    @Test
    fun skipsFixedWidthFields() {
        val fixed32 = byteArrayOf(0x0D, 1, 2, 3, 4) // field 1, wire type 5
        val data = fixed32 + Proto.string(2, "ok")
        assertEquals("ok", Proto.stringAt(listOf(2), data))
    }

    @Test
    fun invalidUtf8IsNotAString() {
        assertNull(Proto.stringAt(listOf(1), Proto.bytes(1, byteArrayOf(0xFF.toByte(), 0xFE.toByte()))))
    }
}

class GoogleStatusTest {
    @Test
    fun parsesCodeAndMessage() {
        val status = GoogleStatus.parse(Proto.int(1, 8) + Proto.string(2, "quota"))!!
        assertEquals(GoogleStatus.Code.ResourceExhausted, status.code)
        assertEquals("quota", status.message)
    }

    @Test
    fun codeZeroAndNonProtobufAreNotStatuses() {
        assertNull(GoogleStatus.parse(Proto.int(1, 0)))
        assertNull(GoogleStatus.parse("<html>nope</html>".toByteArray()))
        assertNull(GoogleStatus.parse(ByteArray(0)))
    }

    @Test
    fun resourceExhaustedMeansStorageFullUnlessRateLimited() {
        val status = GoogleStatus.parse(Proto.int(1, 8))!!
        assertEquals(ErrorKind.StorageFull, status.kind(400))
        assertNull(status.kind(429))
    }

    @Test
    fun authCodesMeanCredentialRejected() {
        assertEquals(ErrorKind.CredentialRejected, GoogleStatus.parse(Proto.int(1, 16))!!.kind(400))
        assertEquals(ErrorKind.CredentialRejected, GoogleStatus.parse(Proto.int(1, 7))!!.kind(400))
    }
}

class GPMCClientRulesTest {
    @Test
    fun retryClassification() {
        assertTrue(GPMCError(ErrorKind.Transport, "x").isRetryable)
        assertTrue(GPMCError(ErrorKind.Server(503), "x").isRetryable)
        assertTrue(GPMCError(ErrorKind.Server(429), "x").isRetryable)
        assertTrue(!GPMCError(ErrorKind.Server(400), "x").isRetryable)
        assertTrue(!GPMCError(ErrorKind.StorageFull, "x").isRetryable)
        assertTrue(!GPMCError(ErrorKind.CredentialRejected, "x").isRetryable)
    }

    @Test
    fun commitProfileMatchesTheIosMapping() {
        assertEquals("Pixel XL", GPMCClient.commitProfile(useQuota = false, saver = false).model)
        assertEquals(3L, GPMCClient.commitProfile(useQuota = false, saver = false).quality)
        assertEquals("Pixel 2", GPMCClient.commitProfile(useQuota = false, saver = true).model)
        assertEquals(1L, GPMCClient.commitProfile(useQuota = false, saver = true).quality)
        assertEquals("Pixel 8", GPMCClient.commitProfile(useQuota = true, saver = false).model)
    }

    @Test
    fun emptyReceiptIsRejected() {
        try {
            GPMCClient.validateReceipt(ByteArray(0))
            fail("empty receipt must not validate")
        } catch (e: GPMCError) {
            assertEquals(ErrorKind.InvalidUploadReceipt, e.kind)
        }
        GPMCClient.validateReceipt(Proto.bytes(2, byteArrayOf(1, 2, 3)))
    }

    @Test
    fun receiptRejectionFollowsInvalidArgument() {
        val invalid = GPMCError(ErrorKind.Server(400), "x", GoogleStatus.parse(Proto.int(1, 3)))
        val other = GPMCError(ErrorKind.Server(400), "x", GoogleStatus.parse(Proto.int(1, 9)))
        val textOnly = GPMCError(ErrorKind.Server(400), "Request contains an invalid Blueprint: not a valid blueprint")
        assertTrue(GPMCClient.rejectsReceipt(invalid))
        assertTrue(!GPMCClient.rejectsReceipt(other))
        assertTrue(GPMCClient.rejectsReceipt(textOnly))
        assertTrue(!GPMCClient.rejectsReceipt(GPMCError(ErrorKind.Transport, "valid blueprint")))
    }

    @Test
    fun explanationPrefersStatusMessage() {
        val body = Proto.int(1, 3) + Proto.string(2, "bad thing")
        assertEquals(" Google said: bad thing", GPMCClient.explanation(body))
        assertEquals("", GPMCClient.explanation(ByteArray(0)))
    }
}

class AuthDataTest {
    private fun credential() = TokenExchange.googlePhotosCredentialBody("abcdef0123456789", "me@example.com", "master token+/=")

    @Test
    fun roundTripsTheCredentialBody() {
        val auth = AuthData.parse(credential())
        assertEquals("me@example.com", auth.values["Email"])
        assertEquals("master token+/=", auth.values["Token"])
        assertEquals("abcdef0123456789", auth.values["androidId"])
    }

    @Test
    fun bodyIsSortedAndPinnedToThePhotosPackage() {
        val body = AuthData.parse(credential()).body
        val keys = body.split("&").map { it.substringBefore("=") }
        assertEquals(keys.sorted(), keys)
        assertTrue(body.contains("app=com.google.android.apps.photos"))
        assertTrue(body.contains("callerPkg=com.google.android.apps.photos"))
        assertTrue(!body.contains("source="))
    }

    @Test
    fun reportsMissingFields() {
        try {
            AuthData.parse("Email=a%40b.com")
            fail("incomplete credentials must not parse")
        } catch (e: GPMCError) {
            assertEquals(ErrorKind.CredentialRejected, e.kind)
            assertTrue(e.message!!.contains("Token"))
        }
    }

    @Test
    fun percentEncodingKeepsOnlyUnreservedCharacters() {
        assertEquals("a%20b%2Bc-._~", Form.percentEncode("a b+c-._~"))
        assertEquals("%C3%A9", Form.percentEncode("é"))
    }

    @Test
    fun parsesAuthResponseLines() {
        val fields = Form.parseLines("Auth=abc=def\nExpiry=123\nnoequals\n")
        assertEquals("abc=def", fields["Auth"])
        assertEquals("123", fields["Expiry"])
    }

    @Test
    fun androidIdIsSixteenHexCharacters() {
        assertTrue(Regex("[0-9a-f]{16}").matches(TokenExchange.randomAndroidId()))
    }
}

class DailyUploadBudgetTest {
    @Test
    fun noLimitAlwaysAllows() {
        assertTrue(DailyUploadBudget.decision(0, 50_000_000_000).allowsUploads)
    }

    @Test
    fun pausesAtTheLimit() {
        assertTrue(DailyUploadBudget.decision(1_000_000_000, 999_999_999).allowsUploads)
        val decision = DailyUploadBudget.decision(1_000_000_000, 1_000_000_000)
        assertTrue(!decision.allowsUploads)
        assertEquals("Daily upload limit reached (1 GB). Resumes tomorrow.", decision.pauseReason)
    }

    @Test
    fun formatsLabels() {
        assertEquals("Off", DailyUploadBudget.label(0))
        assertEquals("500 MB", DailyUploadBudget.label(500_000_000))
        assertEquals("10 GB", DailyUploadBudget.label(10_000_000_000))
        assertEquals("1.5 GB", DailyUploadBudget.formatBytes(1_500_000_000))
    }

    @Test
    fun dayKeyUsesTheLocalDate() {
        val zone = java.time.ZoneId.of("UTC")
        assertEquals("2026-12-09", DailyUploadBudget.dayKey(1_796_817_600_000L, zone))
    }
}
