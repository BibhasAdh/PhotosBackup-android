package com.g8row.photosbackup.gpmc

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64

/**
 * The `google.rpc.Status` Google puts in a protobuf error body: a canonical code
 * in field 1, an English message in field 2. The code is the half worth
 * branching on, the message is prose Google can reword at any time.
 */
class GoogleStatus private constructor(val rawCode: Int, val message: String?) {
    enum class Code(val raw: Int) {
        InvalidArgument(3), DeadlineExceeded(4), PermissionDenied(7), ResourceExhausted(8),
        FailedPrecondition(9), Aborted(10), Unavailable(14), Unauthenticated(16);
    }

    val code: Code? get() = Code.values().firstOrNull { it.raw == rawCode }

    /**
     * What this code means for the item it was raised against, or null to keep
     * the classification the HTTP status already implies.
     */
    fun kind(httpStatus: Int): ErrorKind? = when (code) {
        // Rate limiting shares this code and arrives as 429, already retryable.
        Code.ResourceExhausted -> if (httpStatus == 429) null else ErrorKind.StorageFull
        Code.Unauthenticated, Code.PermissionDenied -> ErrorKind.CredentialRejected
        else -> null
    }

    companion object {
        /** Null when the body is not a status: not protobuf, no code, or code zero (`OK`). */
        fun parse(data: ByteArray): GoogleStatus? {
            if (data.isEmpty()) return null
            val number = try { Proto.number(1, data) } catch (_: ProtoException) { null } ?: return null
            if (number <= 0 || number > Int.MAX_VALUE) return null
            val message = try { Proto.stringAt(listOf(2), data) } catch (_: ProtoException) { null }
            return GoogleStatus(number.toInt(), message)
        }
    }
}

/** What went wrong, in the terms a caller has to act on. */
sealed interface ErrorKind {
    /** Google refused the credential; the account must be reconnected. */
    object CredentialRejected : ErrorKind
    /** `TokenEncrypted=1`, a bound token this build deliberately does not use. */
    object TokenBound : ErrorKind
    /** Network-level failure. */
    object Transport : ErrorKind
    /** Non-2xx from Google. */
    data class Server(val code: Int) : ErrorKind
    /** A response we could not make sense of. */
    object Malformed : ErrorKind
    /** Restart preflight/PUT; never replay this receipt. */
    object InvalidUploadReceipt : ErrorKind
    /** Google says the account has no room left. */
    object StorageFull : ErrorKind
}

class GPMCError(
    val kind: ErrorKind = ErrorKind.Malformed,
    message: String,
    val status: GoogleStatus? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** True when trying again may succeed without the user doing anything. */
    val isRetryable: Boolean
        get() = when (val k = kind) {
            ErrorKind.Transport, ErrorKind.InvalidUploadReceipt -> true
            is ErrorKind.Server -> k.code == 408 || k.code == 429 || k.code >= 500
            else -> false
        }
}

sealed interface UploadOutcome {
    val mediaKey: String
    data class Uploaded(override val mediaKey: String) : UploadOutcome
    data class AlreadyBackedUp(override val mediaKey: String) : UploadOutcome
}

sealed interface UploadPhase {
    data class Hashing(val fraction: Double) : UploadPhase
    object CheckingDuplicate : UploadPhase
    object Preparing : UploadPhase
    data class Sending(val sent: Long, val total: Long) : UploadPhase
    object Finalizing : UploadPhase
}

/** A file to upload. [open] must return the same bytes every time it is called. */
class UploadSource(val size: Long, val open: () -> InputStream)

/** Everything needed to PUT the file and then commit it. */
class PreparedUpload(
    val uploadUrl: String,
    val hash: ByteArray,
    val filename: String,
    val modifiedSeconds: Long,
    val byteCount: Long,
    val receipt: ByteArray? = null,
) {
    fun withReceipt(receipt: ByteArray) =
        PreparedUpload(uploadUrl, hash, filename, modifiedSeconds, byteCount, receipt)
}

class AuthData private constructor(val values: Map<String, String>) {
    /** The `&`-joined form body the auth endpoint wants, signed as Google Photos. */
    val body: String
        get() {
            val send = values.filterKeys { it in REQUIRED }.toMutableMap()
            send["app"] = PHOTOS_PACKAGE
            send["callerPkg"] = PHOTOS_PACKAGE
            return send.keys.sorted().joinToString("&") { key ->
                Form.percentEncode(key) + "=" + Form.percentEncode(send.getValue(key))
            }
        }

    companion object {
        const val PHOTOS_PACKAGE = "com.google.android.apps.photos"
        val REQUIRED = listOf(
            "androidId", "client_sig", "callerSig", "device_country", "Email",
            "google_play_services_version", "lang", "oauth2_foreground", "sdk_version",
            "service", "Token",
        )

        fun parse(text: String): AuthData {
            val parsed = LinkedHashMap<String, String>()
            for (pair in text.trim().split("&")) {
                val eq = pair.indexOf('=')
                if (eq < 0) continue
                parsed[Form.percentDecode(pair.substring(0, eq))] = Form.percentDecode(pair.substring(eq + 1))
            }
            val missing = REQUIRED.filter { parsed[it].isNullOrEmpty() }
            if (missing.isNotEmpty()) {
                throw GPMCError(ErrorKind.CredentialRejected, "Missing auth fields: " + missing.joinToString(", "))
            }
            return AuthData(parsed)
        }
    }
}

/** Streams a file as the PUT body and reports bytes written so far. */
private class StreamBody(
    private val size: Long,
    private val open: () -> InputStream,
    private val onProgress: (Long) -> Unit,
) : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun contentLength() = size
    override fun isOneShot() = true

    override fun writeTo(sink: BufferedSink) {
        val buffer = ByteArray(64 * 1024)
        var sent = 0L
        open().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                sink.write(buffer, 0, read)
                sent += read
                onProgress(sent)
            }
        }
        if (sent != size) throw IOException("File changed while uploading ($sent of $size bytes)")
    }
}

/**
 * Client for the private Google Photos mobile API, ported from
 * GPMC/Core/GPMCClient.swift. The wire format is the same; only the transport
 * differs (OkHttp instead of URLSession).
 */
class GPMCClient(
    authData: String,
    private val http: OkHttpClient = Http.defaultClient(),
) {
    private val auth = AuthData.parse(authData)
    private val authLock = Mutex()
    @Volatile private var token = ""
    @Volatile private var expiryMs = 0L

    val accountEmail: String get() = auth.values["Email"].orEmpty()

    private fun checked(result: HttpResult, operation: String): HttpResult {
        val code = result.status
        if (code == 401 || code == 403) {
            throw GPMCError(
                ErrorKind.CredentialRejected,
                "Google rejected the stored credential (HTTP $code). Connect the account again.",
            )
        }
        if (code !in 200..299) {
            val status = GoogleStatus.parse(result.body)
            val detail = explanation(result.body)
            when (status?.kind(code)) {
                ErrorKind.StorageFull -> throw GPMCError(
                    ErrorKind.StorageFull,
                    "The Google account is out of storage. Free up space in Google Photos, then resume.$detail",
                    status,
                )
                ErrorKind.CredentialRejected -> throw GPMCError(
                    ErrorKind.CredentialRejected,
                    "Google rejected the stored credential during $operation. Connect the account again.$detail",
                    status,
                )
                else -> throw GPMCError(
                    ErrorKind.Server(code),
                    "Google returned HTTP $code during $operation.$detail",
                    status,
                )
            }
        }
        return result
    }

    private suspend fun send(request: Request): HttpResult {
        try {
            return http.newCall(request).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw GPMCError(
                ErrorKind.Transport,
                "Could not reach Google: ${e.message ?: e.javaClass.simpleName}",
                cause = e,
            )
        }
    }

    suspend fun authenticate() {
        val request = Request.Builder()
            .url("https://android.googleapis.com/auth")
            .header("app", AuthData.PHOTOS_PACKAGE)
            .header("device", auth.values.getValue("androidId"))
            .header("User-Agent", "GoogleAuth/1.4 (Pixel XL PQ2A.190205.001); gzip")
            .post(auth.body.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()
        val result = send(request)
        val fields = Form.parseLines(String(result.body, Charsets.UTF_8))
        if (fields["TokenEncrypted"] == "1") {
            throw GPMCError(
                ErrorKind.TokenBound,
                "Google returned an encrypted (bound) token. This build does not implement token binding; import an unbound credential.",
            )
        }
        // The endpoint answers a dead master token with 200 or 403 plus an
        // `Error=` line, so read the body before judging the status code.
        val error = fields["Error"]
        if (!error.isNullOrEmpty()) {
            throw GPMCError(ErrorKind.CredentialRejected, "Google rejected the stored credential ($error). Connect the account again.")
        }
        checked(result, "authentication")
        val value = fields["Auth"]
        if (value.isNullOrEmpty()) {
            throw GPMCError(ErrorKind.CredentialRejected, "Google did not issue a token. Connect the account again.")
        }
        token = value
        expiryMs = fields["Expiry"]?.toDoubleOrNull()?.let { (it * 1000).toLong() }
            ?: (System.currentTimeMillis() + 300_000)
    }

    private suspend fun ensureToken() {
        if (expiryMs > System.currentTimeMillis() + 30_000) return
        authLock.withLock {
            if (expiryMs <= System.currentTimeMillis() + 30_000) authenticate()
        }
    }

    /** Authenticate, then run a dummy hash lookup, mirroring gotohp's FindRemoteMediaByHash. */
    suspend fun validateReadAccess() {
        authenticate()
        val dummyHash = ByteArray(20)
        val check = Proto.bytes(1, Proto.bytes(1, Proto.bytes(1, dummyHash)) + Proto.bytes(2, ByteArray(0)))
        rpc(HASH_CHECK_METHOD, check)
    }

    private fun dataRequest(url: String, body: ByteArray, headers: Map<String, String>): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en_US")
            .post(body.toRequestBody("application/x-protobuf".toMediaType()))
        for ((k, v) in headers) builder.header(k, v)
        return builder.build()
    }

    private suspend fun request(
        url: String,
        body: ByteArray,
        headers: Map<String, String> = emptyMap(),
        operation: String,
        allowReauth: Boolean = true,
    ): HttpResult {
        ensureToken()
        val result = send(dataRequest(url, body, headers))
        // A token revoked elsewhere dies mid-session, so spend one forced
        // refresh on the small replayable data request.
        if (allowReauth && (result.status == 401 || result.status == 403)) {
            expiryMs = 0
            return request(url, body, headers, operation, allowReauth = false)
        }
        return checked(result, operation)
    }

    private suspend fun rpc(method: String, body: ByteArray, ext: Boolean = false, operation: String? = null): ByteArray =
        request(
            "https://photosdata-pa.googleapis.com/6439526531001121323/$method",
            body,
            if (ext) EXT_HEADERS else emptyMap(),
            operation ?: if (method == COMMIT_METHOD) "finalization" else "duplicate check",
        ).body

    /** Create an album holding [mediaKeys] and return its album media key. */
    suspend fun createAlbum(name: String, mediaKeys: List<String>, model: String): String {
        val now = System.currentTimeMillis() / 1000
        var body = Proto.string(1, name) + Proto.int(2, now) + Proto.int(3, 1)
        for (key in mediaKeys) body += Proto.bytes(4, Proto.bytes(1, Proto.string(1, key)))
        body += Proto.bytes(6, ByteArray(0)) + Proto.bytes(7, Proto.int(1, 3)) + Proto.bytes(8, deviceInfo(model))
        val response = rpc(CREATE_ALBUM_METHOD, body, ext = true, operation = "album creation")
        return Proto.stringAt(listOf(1, 1), response)
            ?: throw GPMCError(message = "Google did not return a key for the new album \"$name\".")
    }

    /** Add [mediaKeys] to an existing album. */
    suspend fun addMediaToAlbum(albumKey: String, mediaKeys: List<String>, model: String) {
        var body = ByteArray(0)
        for (key in mediaKeys) body += Proto.string(1, key)
        body += Proto.string(2, albumKey) + Proto.bytes(5, Proto.int(1, 2)) +
            Proto.bytes(6, deviceInfo(model)) + Proto.int(7, System.currentTimeMillis() / 1000)
        rpc(ADD_TO_ALBUM_METHOD, body, ext = true, operation = "adding to an album")
    }

    /**
     * Hash and de-duplicate, then obtain the resumable upload URL. No long
     * transfer happens here. [skipDuplicateCheck] uploads bytes the account
     * already holds, for a user who asked for that.
     */
    suspend fun prepareUpload(
        source: UploadSource,
        filename: String,
        modifiedSeconds: Long,
        skipDuplicateCheck: Boolean = false,
        phase: (UploadPhase) -> Unit = {},
    ): Prepared {
        val (hash, size) = sha1(source, phase)
        if (!skipDuplicateCheck) {
            phase(UploadPhase.CheckingDuplicate)
            remoteMediaKey(hash)?.let { return Prepared.AlreadyBackedUp(it) }
        }
        return Prepared.Ready(startUploadSession(filename, modifiedSeconds, hash, size, phase))
    }

    sealed interface Prepared {
        data class AlreadyBackedUp(val mediaKey: String) : Prepared
        data class Ready(val upload: PreparedUpload) : Prepared
    }

    private suspend fun sha1(source: UploadSource, phase: (UploadPhase) -> Unit): Pair<ByteArray, Long> =
        withContext(Dispatchers.IO) {
            if (source.size <= 0) throw GPMCError(message = "That item is empty; there is nothing to upload.")
            phase(UploadPhase.Hashing(0.0))
            val digest = MessageDigest.getInstance("SHA-1")
            val buffer = ByteArray(1 shl 20)
            var size = 0L
            source.open().use { input ->
                while (true) {
                    ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    size += read
                    phase(UploadPhase.Hashing(minOf(1.0, size.toDouble() / source.size)))
                }
            }
            if (size == 0L) throw GPMCError(message = "That item is empty; there is nothing to upload.")
            digest.digest() to size
        }

    /** `PhotosReadItemsByContentHash`. */
    private suspend fun remoteMediaKey(hash: ByteArray): String? {
        val check = Proto.bytes(1, Proto.bytes(1, Proto.bytes(1, hash)) + Proto.bytes(2, ByteArray(0)))
        return Proto.stringAt(listOf(1, 2, 2, 1), rpc(HASH_CHECK_METHOD, check))
    }

    private suspend fun startUploadSession(
        filename: String,
        modifiedSeconds: Long,
        hash: ByteArray,
        size: Long,
        phase: (UploadPhase) -> Unit,
    ): PreparedUpload {
        phase(UploadPhase.Preparing)
        val body = Proto.int(1, 2) + Proto.int(2, 2) + Proto.int(3, 1) + Proto.int(4, 3) + Proto.int(7, size)
        val result = request(
            UPLOAD_ENDPOINT,
            body,
            mapOf(
                "X-Goog-Hash" to "sha1=" + Base64.getEncoder().encodeToString(hash),
                "X-Upload-Content-Length" to size.toString(),
            ),
            operation = "upload initialization",
        )
        val uploadId = result.headers["X-GUploader-UploadID"]
        if (uploadId.isNullOrEmpty()) throw GPMCError(message = "Google did not return an upload ID.")
        return PreparedUpload(
            uploadUrl = "$UPLOAD_ENDPOINT?upload_id=" + Form.percentEncode(uploadId),
            hash = hash,
            filename = filename,
            modifiedSeconds = modifiedSeconds,
            byteCount = size,
        )
    }

    /** Run the file PUT and return the upload with its receipt attached. */
    suspend fun transfer(
        prepared: PreparedUpload,
        source: UploadSource,
        phase: (UploadPhase) -> Unit = {},
    ): PreparedUpload {
        prepared.receipt?.let {
            validateReceipt(it)
            return prepared
        }
        ensureToken()
        val total = prepared.byteCount
        phase(UploadPhase.Sending(0, total))
        val body = StreamBody(total, source.open) { sent -> phase(UploadPhase.Sending(sent, total)) }
        val request = Request.Builder()
            .url(prepared.uploadUrl)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en_US")
            .put(body)
            .build()
        val result = checked(send(request), "file transfer")
        validateReceipt(result.body)
        return prepared.withReceipt(result.body)
    }

    /**
     * Commit the receipt. [useQuota] and [saver] are passed per call, so the
     * committed policy is always the one the user has set now.
     */
    suspend fun commit(
        prepared: PreparedUpload,
        useQuota: Boolean,
        saver: Boolean,
        phase: (UploadPhase) -> Unit = {},
    ): UploadOutcome {
        val receipt = prepared.receipt
            ?: throw GPMCError(message = "The upload has not finished transferring yet.")
        validateReceipt(receipt)
        phase(UploadPhase.Finalizing)
        val profile = commitProfile(useQuota, saver)
        val metadata = Proto.bytes(1, receipt) +
            Proto.string(2, prepared.filename) +
            Proto.bytes(3, prepared.hash) +
            Proto.bytes(4, Proto.int(1, maxOf(0L, prepared.modifiedSeconds)) + Proto.int(2, 46_000_000)) +
            Proto.int(7, profile.quality) +
            Proto.int(10, 1)
        val device = deviceInfo(profile.model)
        val committed = try {
            rpc(COMMIT_METHOD, Proto.bytes(1, metadata) + Proto.bytes(2, device) + Proto.bytes(3, byteArrayOf(1, 3)), ext = true)
        } catch (e: GPMCError) {
            if (rejectsReceipt(e)) throw GPMCError(ErrorKind.InvalidUploadReceipt, e.message.orEmpty(), e.status)
            throw e
        }
        val key = Proto.stringAt(listOf(1, 3, 1), committed)
            ?: throw GPMCError(message = "Google rejected the upload during finalization.")
        return UploadOutcome.Uploaded(key)
    }

    /** Prepare, transfer and commit one file in a single call. */
    suspend fun upload(
        source: UploadSource,
        filename: String,
        modifiedSeconds: Long,
        useQuota: Boolean,
        saver: Boolean,
        phase: (UploadPhase) -> Unit = {},
    ): UploadOutcome = when (val prepared = prepareUpload(source, filename, modifiedSeconds, phase = phase)) {
        is Prepared.AlreadyBackedUp -> UploadOutcome.AlreadyBackedUp(prepared.mediaKey)
        is Prepared.Ready -> {
            val completed = transfer(prepared.upload, source, phase)
            commit(completed, useQuota, saver, phase)
        }
    }

    class CommitProfile(val model: String, val quality: Long)

    companion object {
        // photosdata-pa method ids (gotohp @ 0637c745, backend/api.go).
        private const val HASH_CHECK_METHOD = "5084965799730810217"
        private const val COMMIT_METHOD = "16538846908252377752"
        private const val CREATE_ALBUM_METHOD = "8386163679468898444"
        private const val ADD_TO_ALBUM_METHOD = "484917746253879292"
        private const val UPLOAD_ENDPOINT = "https://photos.googleapis.com/data/upload/uploadmedia/interactive"
        private const val USER_AGENT =
            "com.google.android.apps.photos/49029607 (Linux; U; Android 9; en_US; Pixel XL; Build/PQ2A.190205.001; Cronet/127.0.6510.5) (gzip)"

        /**
         * Only some photosdata-pa calls carry these. The hash lookup deliberately
         * does not, and sending them there gets the request rejected with HTTP 400.
         */
        private val EXT_HEADERS = mapOf(
            "x-goog-ext-173412678-bin" to "CgcIAhClARgC",
            "x-goog-ext-174067345-bin" to "CgIIAg==",
        )

        /** The upload device the commit and album calls declare: 3 model, 4 make, 5 API level. */
        fun deviceInfo(model: String): ByteArray =
            Proto.string(3, model) + Proto.string(4, "Google") + Proto.int(5, 28)

        /**
         * The device model and quality code a commit declares. The model decides
         * how Google accounts for the upload's storage; the quality code asks for
         * original bytes (3) or Storage Saver (1).
         */
        fun commitProfile(useQuota: Boolean, saver: Boolean): CommitProfile =
            CommitProfile(
                model = if (useQuota) "Pixel 8" else if (saver) "Pixel 2" else "Pixel XL",
                quality = if (saver) 1 else 3,
            )

        /** CommitToken field 2 holds the opaque upload token; an empty message is not a receipt. */
        fun validateReceipt(receipt: ByteArray) {
            val token = try {
                Proto.fields(receipt)[2]?.firstOrNull()
            } catch (_: ProtoException) {
                null
            }
            if (token == null || token.isEmpty()) {
                throw GPMCError(
                    ErrorKind.InvalidUploadReceipt,
                    "Google did not return a usable upload receipt. The file must be transferred again.",
                )
            }
        }

        /**
         * Whether a commit failure says the receipt itself is unusable, so the
         * item is worth another preflight and transfer. INVALID_ARGUMENT is the
         * structural signal; the message check is the fallback for a rejection
         * without a parseable status.
         */
        fun rejectsReceipt(error: GPMCError): Boolean {
            if (error.kind !is ErrorKind.Server) return false
            error.status?.code?.let { return it == GoogleStatus.Code.InvalidArgument }
            return error.message.orEmpty().contains("valid blueprint", ignoreCase = true)
        }

        /**
         * Google's error bodies are the only thing that says why a request was
         * rejected. Prefer the status message, fall back to a printable body, and
         * keep a hex prefix for anything else.
         */
        fun explanation(data: ByteArray, limit: Int = 240): String {
            if (data.isEmpty()) return ""
            val text = GoogleStatus.parse(data)?.message ?: String(data, Charsets.UTF_8)
            val printable = text.isNotEmpty() && text.all { it == '\n' || it == '\t' || (it.code >= 0x20 && it.code != 0x7F) }
            val detail = if (printable) {
                text.trim().take(limit)
            } else {
                "0x" + data.take(limit / 4).joinToString("") { "%02x".format(it) }
            }
            return if (detail.isEmpty()) "" else " Google said: $detail"
        }
    }
}
