package ir.atieh.formocr.net

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The whole networking layer of this app: `HttpURLConnection`, nothing else.
 *
 * ## Why the app now has a network layer at all
 *
 * Until 1.14.0 the APK had **no** INTERNET permission and the manifest said so;
 * that promise was "your forms never leave the phone, and the app cannot upload
 * them even by accident".  Dataset upload and model delivery cannot be built on
 * a permission the app does not have, so the promise is now stated precisely and
 * enforced by code instead of by absence:
 *
 *  * recognition, scanning, storage, exports and the review UI never touch this
 *    file — a unit test asserts that `pipeline/` and the OCR readers have no
 *    network references;
 *  * every request goes to one host, pinned in `network_security_config.xml`
 *    (GitHub only), over TLS, and the only things sent are a dataset the user
 *    explicitly exported and a token the user explicitly entered;
 *  * sending is opt-in: with no account configured the app never opens a socket.
 *
 * ## Retry
 *
 * Uploads fail on trains and in tunnels.  [Retry] retries the failures that are
 * worth retrying (I/O, 5xx, 429) with exponential backoff, and never retries a
 * 4xx that means "this will never work" (bad token, wrong repo, file too big).
 * The call is idempotent by construction: the dataset path contains its own
 * SHA-256, so a retried PUT either creates the same file or reports that it is
 * already there.
 */
object Http {

    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 90_000

    data class Response(
        val code: Int,
        val body: String,
        val headers: Map<String, String> = emptyMap()
    ) {
        val ok: Boolean get() = code in 200..299

        /** GitHub puts the real reason in `message`; never hide it. */
        fun message(): String? = runCatching {
            val root = ir.atieh.formocr.pipeline.training.Json.parseObjectOrEmpty(body)
            (root["message"] as? String)
                ?: (root["error_description"] as? String)
                ?: (root["error"] as? String)
        }.getOrNull()
    }

    /** One request, no retry. Throws [IOException] for transport-level faults. */
    fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null
    ): Response {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "FormOcr-Android")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (contentType != null) setRequestProperty("Content-Type", contentType)
            if (body != null) {
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val headers = LinkedHashMap<String, String>()
            for ((name, values) in connection.headerFields) {
                if (name != null && values != null) headers[name] = values.joinToString(",")
            }
            return Response(code, text, headers)
        } finally {
            connection.disconnect()
        }
    }

    /** Streams a large asset straight to [dest] (models and datasets are MBs). */
    fun download(url: String, dest: File, headers: Map<String, String> = emptyMap()): Response {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "FormOcr-Android")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val text = connection.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                return Response(code, text)
            }
            dest.parentFile?.mkdirs()
            connection.inputStream.use { input ->
                dest.outputStream().buffered(64 * 1024).use { output -> input.copyTo(output, 64 * 1024) }
            }
            return Response(code, "")
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Retry policy for uploads and downloads.
 *
 * Deliberately boring: a fixed attempt count, exponential backoff, and a clear
 * rule about what is retried.  A 401 or 404 retried three times is three minutes
 * of the user's life spent proving the same thing.
 */
data class Retry(val attempts: Int = 3, val initialDelayMs: Long = 1_500, val maxDelayMs: Long = 20_000) {

    /** Should a response with this status be retried? */
    fun retryable(response: Http.Response?): Boolean {
        val code = response?.code ?: return true              // transport fault
        return code == 429 || code in 500..599
    }

    fun backoffMs(attempt: Int): Long {
        var delay = initialDelayMs
        repeat(attempt.coerceAtLeast(0)) { delay = (delay * 2).coerceAtMost(maxDelayMs) }
        return delay
    }

    /**
     * Runs [block] until it returns a non-retryable response or the attempts run
     * out.  The last response (or the last exception) is what the caller sees;
     * nothing is swallowed.
     */
    fun run(block: (attempt: Int) -> Http.Response): Http.Response {
        var last: Http.Response? = null
        var lastError: Throwable? = null
        for (attempt in 0 until attempts) {
            if (attempt > 0) Thread.sleep(backoffMs(attempt - 1))
            try {
                val response = block(attempt)
                last = response
                if (!retryable(response)) return response
            } catch (t: IOException) {
                // SocketTimeoutException, ConnectException, UnknownHostException
                // and "connection reset" all land here: transport faults, which
                // are exactly the ones worth another attempt.
                lastError = t
            }
        }
        return last ?: throw (lastError ?: IOException("شبکه در دسترس نیست"))
    }

    /** Same policy for a streamed download, which reports success by code. */
    fun download(block: (attempt: Int) -> Http.Response): Http.Response {
        var last: Http.Response? = null
        var lastError: Throwable? = null
        for (attempt in 0 until attempts) {
            if (attempt > 0) Thread.sleep(backoffMs(attempt - 1))
            try {
                val response = block(attempt)
                last = response
                if (!retryable(response)) return response
            } catch (t: IOException) {
                lastError = t
            }
        }
        return last ?: throw (lastError ?: IOException("شبکه در دسترس نیست"))
    }
}
