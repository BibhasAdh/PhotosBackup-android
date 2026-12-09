package com.g8row.photosbackup.gpmc

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A fully read HTTP response. */
class HttpResult(val status: Int, val headers: Headers, val body: ByteArray)

/** Suspends until the call finishes and cancels the call if the coroutine is cancelled. */
suspend fun Call.await(): HttpResult = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                response.use { r ->
                    val body = r.body?.bytes() ?: ByteArray(0)
                    if (continuation.isActive) continuation.resume(HttpResult(r.code, r.headers, body))
                }
            } catch (e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        }
    })
}

object Http {
    /**
     * Shared client. No cache is installed: these authenticated protobuf calls
     * are stateful and never benefit from one.
     */
    fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
}

/** `application/x-www-form-urlencoded` helpers matching the iOS encoder. */
object Form {
    private const val UNRESERVED = "-._~"

    fun encode(pairs: List<Pair<String, String>>): String =
        pairs.joinToString("&") { (k, v) -> percentEncode(k) + "=" + percentEncode(v) }

    /** Percent-encodes everything except letters, digits and `-._~`. */
    fun percentEncode(value: String): String {
        val out = StringBuilder()
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = (byte.toInt() and 0xFF).toChar()
            if ((c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || UNRESERVED.indexOf(c) >= 0) {
                out.append(c)
            } else {
                out.append('%').append("%02X".format(byte.toInt() and 0xFF))
            }
        }
        return out.toString()
    }

    fun percentDecode(value: String): String = try {
        java.net.URLDecoder.decode(value, "UTF-8")
    } catch (_: IllegalArgumentException) {
        value
    }

    /** Google's auth endpoint answers with `Key=Value` lines. */
    fun parseLines(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (line in text.lines()) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            out[line.substring(0, eq)] = line.substring(eq + 1)
        }
        return out
    }
}
