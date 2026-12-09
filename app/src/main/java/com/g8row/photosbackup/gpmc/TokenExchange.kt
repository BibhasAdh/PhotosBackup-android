package com.g8row.photosbackup.gpmc

import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.SecureRandom

/**
 * oauth_token -> Android master token -> Google Photos credential.
 *
 * Field names and values are taken from gotohp @ 0637c745 (backend/googleauth.go).
 * Port of App/Sources/TokenExchange.swift.
 */
object TokenExchange {

    class Failure(val stage: String, val detail: String) : Exception("$stage: $detail")

    class Result(
        val androidId: String,
        val email: String,
        val masterToken: String,
        val photosAccessToken: String,
        val photosTokenExpiryMs: Long?,
        /** The `&`-joined form body [GPMCClient] consumes for the Photos API. */
        val authData: String,
        /** True when Google returned `TokenEncrypted=1`, a bound token this app cannot use. */
        val encrypted: Boolean,
    )

    private const val AUTH_URL = "https://android.clients.google.com/auth"
    // First-party "android" package signature (ac2dm step).
    private const val ANDROID_SIG = "38918a453d07199354f8b19af05ec6562ced5788"
    // Google Photos package signature (credential step).
    private const val PHOTOS_SIG = "24bb24c05e47e0aefa68a58a766179d9b613a600"

    suspend fun run(
        oauthToken: String,
        androidId: String = randomAndroidId(),
        http: OkHttpClient = Http.defaultClient(),
    ): Result {
        // A 3xx here means the token was not usable, so never follow it.
        val client = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

        val (masterToken, email) = exchangeOAuthToken(oauthToken, androidId, client)
        val credential = googlePhotosCredentialBody(androidId, email, masterToken)
        val (accessToken, expiry) = redeemCredential(credential, client)

        return Result(
            androidId = androidId,
            email = email,
            masterToken = masterToken,
            photosAccessToken = accessToken,
            photosTokenExpiryMs = expiry,
            authData = credential,
            encrypted = false,
        )
    }

    fun oauthExchangePairs(oauthToken: String, androidId: String): List<Pair<String, String>> = listOf(
        "accountType" to "HOSTED_OR_GOOGLE",
        "Email" to "oauth-token@example.com", // placeholder; the real value comes back
        "has_permission" to "1",
        "add_account" to "1",
        "ACCESS_TOKEN" to "1",
        "Token" to oauthToken,
        "service" to "ac2dm",
        "source" to "android",
        "androidId" to androidId,
        "device_country" to "us",
        "operatorCountry" to "us",
        "lang" to "en",
        "sdk_version" to "17",
        "google_play_services_version" to "240913000",
        "client_sig" to ANDROID_SIG,
        "callerSig" to ANDROID_SIG,
        "droidguard_results" to "dummy123",
    )

    fun googlePhotosCredentialPairs(androidId: String, email: String, masterToken: String): List<Pair<String, String>> = listOf(
        "androidId" to androidId,
        "app" to AuthData.PHOTOS_PACKAGE,
        "callerPkg" to AuthData.PHOTOS_PACKAGE,
        "callerSig" to PHOTOS_SIG,
        "client_sig" to PHOTOS_SIG,
        "device_country" to "us",
        "Email" to email,
        "google_play_services_version" to "240913000",
        "lang" to "en_US",
        "oauth2_foreground" to "1",
        "operatorCountry" to "us",
        "sdk_version" to "33",
        "service" to "oauth2:openid https://www.googleapis.com/auth/mobileapps.native https://www.googleapis.com/auth/photos.native",
        "source" to "android",
        "Token" to masterToken,
    )

    fun googlePhotosCredentialBody(androidId: String, email: String, masterToken: String): String =
        Form.encode(googlePhotosCredentialPairs(androidId, email, masterToken))

    private suspend fun exchangeOAuthToken(oauthToken: String, androidId: String, client: OkHttpClient): Pair<String, String> {
        val body = Form.encode(oauthExchangePairs(oauthToken, androidId))
        val fields = Form.parseLines(String(post(body, client, "master token"), Charsets.UTF_8))

        fields["Error"]?.let { error ->
            throw Failure("master token", googleError(error, fields["Url"], fields["ErrorDetail"]))
        }
        val token = fields["Token"]
        if (token.isNullOrEmpty()) {
            throw Failure(
                "master token",
                "Google accepted the request but returned no master token. " +
                    "The oauth_token is likely stale; repeat the EmbeddedSetup sign-in.",
            )
        }
        if (fields["TokenEncrypted"] == "1") {
            throw Failure("master token", "Google returned TokenEncrypted=1 (token binding), which this app cannot use.")
        }
        val email = fields["Email"]?.trim()?.takeIf { it.contains("@") } ?: "unknown"
        return token to email
    }

    private suspend fun redeemCredential(body: String, client: OkHttpClient): Pair<String, Long?> {
        val fields = Form.parseLines(String(post(body, client, "photos token"), Charsets.UTF_8))
        fields["Error"]?.let { error ->
            throw Failure("photos token", googleError(error, fields["Url"], fields["ErrorDetail"]))
        }
        if (fields["TokenEncrypted"] == "1") {
            throw Failure("photos token", "Google returned TokenEncrypted=1 (token binding), which this app cannot use.")
        }
        val auth = fields["Auth"]
        if (auth.isNullOrEmpty()) throw Failure("photos token", "No Auth field in the response.")
        val expiry = fields["Expiry"]?.toDoubleOrNull()?.let { (it * 1000).toLong() }
        return auth to expiry
    }

    private suspend fun post(body: String, client: OkHttpClient, stage: String): ByteArray {
        val request = Request.Builder()
            .url(AUTH_URL)
            .header("User-Agent", "GoogleAuth/1.4")
            .header("Accept-Encoding", "identity")
            .post(body.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()
        val result = try {
            client.newCall(request).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw Failure(stage, "Network error: ${e.message ?: e.javaClass.simpleName}")
        }
        if (result.status in 300..399) {
            throw Failure(stage, "Google redirected the auth request (HTTP ${result.status}); the oauth_token was rejected.")
        }
        // 403 still carries an Error= body worth surfacing.
        if (result.status != 200 && result.status != 403) {
            throw Failure(stage, "HTTP ${result.status}. " + String(result.body.copyOf(minOf(200, result.body.size)), Charsets.UTF_8))
        }
        return result.body
    }

    private fun googleError(code: String, url: String?, detail: String?): String = when (code) {
        "BadAuthentication" -> "BadAuthentication: the oauth_token is invalid or already spent."
        "NeedsBrowser", "DeviceManagementRequiredOrSyncDisabled" ->
            "$code: Google wants an interactive challenge; complete it in a browser and try again."
        else -> buildString {
            append(code)
            if (detail != null) append(" ($detail)")
            if (url != null) append(" see $url")
        }
    }

    /** 16 hex characters, matching gotohp's generator. */
    fun randomAndroidId(): String {
        val random = SecureRandom()
        val hex = "0123456789abcdef"
        return String(CharArray(16) { hex[random.nextInt(16)] })
    }
}
