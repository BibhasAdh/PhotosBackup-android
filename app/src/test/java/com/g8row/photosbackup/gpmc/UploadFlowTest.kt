package com.g8row.photosbackup.gpmc

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

/**
 * Drives the real client through the whole upload sequence against a local fake
 * of Google's endpoints. An interceptor repoints every request at the fake
 * server, so no production code changes for the test.
 */
class UploadFlowTest {
    private lateinit var server: MockWebServer
    private val recorded = mutableListOf<RecordedRequest>()

    private val content = "pretend these are the bytes of a photo".toByteArray()
    private val receipt = Proto.bytes(2, byteArrayOf(1, 2, 3))

    // Behaviour knobs each test sets before running.
    private var existingKey: String? = null
    private var authReply = "Auth=token-1\nExpiry=${System.currentTimeMillis() / 1000 + 3600}\n"
    private var authStatus = 200
    private var commitStatus = 200
    private var commitBody: ByteArray = Proto.bytes(1, Proto.bytes(3, Proto.string(1, "MEDIA-KEY")))
    private var dataStatus = 200

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(recorded) { recorded += request }
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/auth") ->
                        MockResponse().setResponseCode(authStatus).setBody(authReply)
                    dataStatus != 200 && path.startsWith("/6439526531001121323/") ->
                        MockResponse().setResponseCode(dataStatus)
                    path.endsWith("/5084965799730810217") -> {
                        val key = existingKey
                        val body = if (key == null) ByteArray(0)
                        else Proto.bytes(1, Proto.bytes(2, Proto.bytes(2, Proto.string(1, key))))
                        MockResponse().setBody(Buffer().write(body))
                    }
                    request.method == "POST" && path.startsWith("/data/upload/uploadmedia/interactive") ->
                        MockResponse().setHeader("X-GUploader-UploadID", "upload-42")
                    request.method == "PUT" && path.startsWith("/data/upload/uploadmedia/interactive") ->
                        MockResponse().setBody(Buffer().write(receipt))
                    path.endsWith("/16538846908252377752") ->
                        MockResponse().setResponseCode(commitStatus).setBody(Buffer().write(commitBody))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun stop() {
        server.shutdown()
    }

    private fun client(): GPMCClient {
        val http = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val original = chain.request()
                val url = original.url.newBuilder()
                    .scheme("http").host(server.hostName).port(server.port).build()
                chain.proceed(original.newBuilder().url(url).build())
            }
            .build()
        val creds = TokenExchange.googlePhotosCredentialBody("abcdef0123456789", "me@example.com", "master-token")
        return GPMCClient(creds, http)
    }

    private fun source() = UploadSource(content.size.toLong()) { content.inputStream() }

    private fun requests(match: (RecordedRequest) -> Boolean) = synchronized(recorded) { recorded.filter(match) }

    @Test
    fun uploadsANewPhotoEndToEnd() = runBlocking {
        val phases = mutableListOf<UploadPhase>()
        val outcome = client().upload(
            source(), "IMG_0001.jpg", modifiedSeconds = 1_700_000_000L,
            useQuota = false, saver = false,
        ) { synchronized(phases) { phases += it } }

        assertEquals(UploadOutcome.Uploaded("MEDIA-KEY"), outcome)

        // Phases arrive in order: hash, duplicate check, session, PUT, commit.
        val kinds = phases.map { it::class.simpleName }
        assertEquals("Hashing", kinds.first())
        assertEquals(listOf("CheckingDuplicate", "Preparing"), kinds.filter { it == "CheckingDuplicate" || it == "Preparing" })
        assertEquals("Finalizing", kinds.last())
        val sent = phases.filterIsInstance<UploadPhase.Sending>()
        assertEquals(content.size.toLong(), sent.last().sent)

        // The session start declares the exact SHA-1 and length.
        val sha1 = MessageDigest.getInstance("SHA-1").digest(content)
        val start = requests { it.method == "POST" && it.path!!.startsWith("/data/upload") }.single()
        assertEquals("sha1=" + Base64.getEncoder().encodeToString(sha1), start.getHeader("X-Goog-Hash"))
        assertEquals(content.size.toString(), start.getHeader("X-Upload-Content-Length"))
        assertEquals("Bearer token-1", start.getHeader("Authorization"))

        // The PUT carries the file bytes unchanged to the upload id it was given.
        val put = requests { it.method == "PUT" }.single()
        assertTrue(put.path!!.endsWith("upload_id=upload-42"))
        assertArrayEquals(content, put.body.readByteArray())

        // The commit carries the receipt, filename, hash and "original quality".
        val commit = requests { it.path!!.endsWith("/16538846908252377752") }.single()
        assertEquals("CgcIAhClARgC", commit.getHeader("x-goog-ext-173412678-bin"))
        val body = commit.body.readByteArray()
        val metadata = Proto.fields(body)[1]!!.single()
        val fields = Proto.fields(metadata)
        assertArrayEquals(receipt, fields[1]!!.single())
        assertEquals("IMG_0001.jpg", String(fields[2]!!.single()))
        assertArrayEquals(sha1, fields[3]!!.single())
        assertEquals(3L, Proto.number(7, metadata))
        assertEquals(1_700_000_000L, Proto.number(1, fields[4]!!.single()))
        assertEquals("Pixel XL", Proto.stringAt(listOf(2, 3), body))

        // The duplicate check must not carry the ext headers (Google answers 400 if it does).
        val check = requests { it.path!!.endsWith("/5084965799730810217") }.single()
        assertNull(check.getHeader("x-goog-ext-173412678-bin"))
    }

    @Test
    fun skipsTheUploadWhenGoogleAlreadyHasTheBytes() = runBlocking {
        existingKey = "EXISTING-KEY"
        val outcome = client().upload(source(), "IMG_0002.jpg", 1L, useQuota = false, saver = false)
        assertEquals(UploadOutcome.AlreadyBackedUp("EXISTING-KEY"), outcome)
        assertTrue(requests { it.method == "PUT" }.isEmpty())
        assertTrue(requests { it.path!!.endsWith("/16538846908252377752") }.isEmpty())
    }

    @Test
    fun storageSaverAndQuotaChangeTheCommitProfile() = runBlocking {
        client().upload(source(), "a.jpg", 1L, useQuota = false, saver = true)
        val commit = requests { it.path!!.endsWith("/16538846908252377752") }.single()
        val body = commit.body.readByteArray()
        assertEquals(1L, Proto.number(7, Proto.fields(body)[1]!!.single()))
        assertEquals("Pixel 2", Proto.stringAt(listOf(2, 3), body))
    }

    @Test
    fun reusesOneTokenAcrossCalls() = runBlocking {
        val c = client()
        c.upload(source(), "a.jpg", 1L, useQuota = false, saver = false)
        c.upload(source(), "b.jpg", 1L, useQuota = false, saver = false)
        assertEquals(1, requests { it.path!!.startsWith("/auth") }.size)
    }

    @Test
    fun refusedCredentialIsReportedAsCredentialRejected() = runBlocking {
        authReply = "Error=BadAuthentication\n"
        authStatus = 403
        try {
            client().upload(source(), "a.jpg", 1L, useQuota = false, saver = false)
            fail("expected a rejected credential")
        } catch (e: GPMCError) {
            assertEquals(ErrorKind.CredentialRejected, e.kind)
            assertTrue(!e.isRetryable)
        }
        assertTrue(requests { it.method == "PUT" }.isEmpty())
    }

    @Test
    fun boundTokenIsRefused() = runBlocking {
        authReply = "Auth=x\nTokenEncrypted=1\n"
        try {
            client().validateReadAccess()
            fail("expected a bound token to be refused")
        } catch (e: GPMCError) {
            assertEquals(ErrorKind.TokenBound, e.kind)
        }
    }

    @Test
    fun a401RefreshesTheTokenOnceThenGivesUp() = runBlocking {
        dataStatus = 401
        try {
            client().upload(source(), "a.jpg", 1L, useQuota = false, saver = false)
            fail("expected a rejected credential")
        } catch (e: GPMCError) {
            assertEquals(ErrorKind.CredentialRejected, e.kind)
        }
        // One initial token plus exactly one forced refresh.
        assertEquals(2, requests { it.path!!.startsWith("/auth") }.size)
    }

    @Test
    fun outOfStorageIsNotRetryable() = runBlocking {
        commitStatus = 400
        commitBody = Proto.int(1, 8) + Proto.string(2, "quota exceeded")
        try {
            client().upload(source(), "a.jpg", 1L, useQuota = false, saver = false)
            fail("expected storage full")
        } catch (e: GPMCError) {
            assertEquals(ErrorKind.StorageFull, e.kind)
            assertTrue(!e.isRetryable)
            assertTrue(e.message!!.contains("quota exceeded"))
        }
    }

    @Test
    fun invalidArgumentOnCommitRestartsTheTransfer() = runBlocking {
        commitStatus = 400
        commitBody = Proto.int(1, 3) + Proto.string(2, "bad receipt")
        try {
            client().upload(source(), "a.jpg", 1L, useQuota = false, saver = false)
            fail("expected an invalid receipt")
        } catch (e: GPMCError) {
            assertEquals(ErrorKind.InvalidUploadReceipt, e.kind)
            assertTrue(e.isRetryable)
        }
    }

    @Test
    fun serverErrorsAreRetryableAndEmptyFilesAreNot() = runBlocking {
        dataStatus = 503
        try {
            client().upload(source(), "a.jpg", 1L, useQuota = false, saver = false)
            fail("expected a server error")
        } catch (e: GPMCError) {
            assertEquals(ErrorKind.Server(503), e.kind)
            assertTrue(e.isRetryable)
        }
        try {
            client().upload(UploadSource(0) { ByteArray(0).inputStream() }, "empty.jpg", 1L, useQuota = false, saver = false)
            fail("expected an empty file to be refused")
        } catch (e: GPMCError) {
            assertTrue(!e.isRetryable)
        }
    }

    @Test
    fun albumCallsCarryTheExpectedFields() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(recorded) { recorded += request }
                return when {
                    request.path!!.startsWith("/auth") -> MockResponse().setBody(authReply)
                    request.path!!.endsWith("/8386163679468898444") ->
                        MockResponse().setBody(Buffer().write(Proto.bytes(1, Proto.string(1, "ALBUM-KEY"))))
                    else -> MockResponse()
                }
            }
        }
        val c = client()
        assertEquals("ALBUM-KEY", c.createAlbum("Holiday", listOf("k1", "k2"), "Pixel XL"))
        c.addMediaToAlbum("ALBUM-KEY", listOf("k3"), "Pixel XL")

        val create = requests { it.path!!.endsWith("/8386163679468898444") }.single().body.readByteArray()
        assertEquals("Holiday", Proto.stringAt(listOf(1), create))
        assertEquals(2, Proto.fields(create)[4]!!.size)
        val add = requests { it.path!!.endsWith("/484917746253879292") }.single().body.readByteArray()
        assertEquals("k3", Proto.stringAt(listOf(1), add))
        assertEquals("ALBUM-KEY", Proto.stringAt(listOf(2), add))
    }
}
