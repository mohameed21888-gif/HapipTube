package com.hapiptube.app.data.download

import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Downloads one file in HTTP Range chunks (D-016 item 16: real pause/resume).
 *
 * Why chunks: YouTube throttles a single long un-ranged request; asking for a few MB at a time keeps full speed,
 * and every finished chunk is already on disk, so a stopped download continues from `file.length()`.
 *
 * Errors: 429 / 5xx / dropped connection -> [IOException] (caller retries with backoff);
 * 403 / 404 / 410 -> [StreamExpiredException] (the signed URL died: caller re-resolves and continues).
 */
class ChunkedHttpDownloader(private val client: OkHttpClient) {

    class StreamExpiredException(message: String) : Exception(message)

    /** The host the caller asked for; OkHttp copies request tags onto redirects, so each hop can compare against it. */
    private class Origin(val host: String)

    // Security (phase 6 audit): OkHttp drops "Authorization" on a cross-host redirect but NOT a hand-set "Cookie".
    // Connector / browser downloads carry the site's cookies, so they must never follow a redirect to another host.
    private val safeClient: OkHttpClient = client.newBuilder().addNetworkInterceptor(Interceptor { chain ->
        var req = chain.request()
        val origin = req.tag(Origin::class.java)
        if (origin != null && !req.url.host.equals(origin.host, ignoreCase = true)) {
            // Cross-host hop: forward only neutral transport headers. Cookie/Authorization/Referer and any custom header a
            // connector or the browser set belong to the original host and must not leak to the redirect target.
            val b = req.newBuilder()
            req.headers.names().filter { it.lowercase() !in NEUTRAL_HEADERS }.forEach { b.removeHeader(it) }
            req = b.build()
        }
        chain.proceed(req)
    }).build()

    data class Probe(val totalBytes: Long?, val rangeSupported: Boolean)

    suspend fun probe(url: String, headers: Map<String, String>): Probe {
        execute(request(url, headers, "bytes=0-0")).use { r ->
            check(r)
            if (r.code == 206) {
                val total = parseTotal(r.header("Content-Range"))
                return Probe(total, rangeSupported = total != null)
            }
            // 200: the server ignored Range. Size is still known from Content-Length; resume is not possible.
            return Probe(r.body?.contentLength()?.takeIf { it > 0 }, rangeSupported = false)
        }
    }

    /**
     * Appends to [dest] until it holds [total] bytes. [onBytes] receives the TOTAL bytes now on disk.
     * With [rangeSupported] false the file is rewritten from zero in a single request.
     */
    suspend fun download(
        url: String,
        headers: Map<String, String>,
        dest: File,
        total: Long?,
        rangeSupported: Boolean,
        onBytes: suspend (Long) -> Unit
    ) {
        if (!rangeSupported || total == null) {
            dest.delete()
            downloadWhole(url, headers, dest, total, onBytes)
            return
        }
        var pos = dest.length()
        if (pos > total) { dest.delete(); pos = 0 } // corrupt leftovers: start over
        onBytes(pos)
        while (pos < total) {
            val end = minOf(pos + CHUNK_BYTES - 1, total - 1)
            execute(request(url, headers, "bytes=$pos-$end")).use { r ->
                check(r)
                if (r.code != 206) throw IOException("المصدر لم يلتزم بطلب الجزء (كود ${r.code})")
                val body = r.body ?: throw IOException("استجابة فارغة من المصدر")
                var received = 0L
                body.byteStream().use { input ->
                    FileOutputStream(dest, true).use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                            received += n
                            if (received > end - pos + 1) throw IOException("المصدر أرسل أكثر من الجزء المطلوب")
                            onBytes(pos + received)
                        }
                    }
                }
                if (received != end - pos + 1) throw IOException("جزء ناقص ($received من ${end - pos + 1})")
                pos += received
            }
        }
    }

    private suspend fun downloadWhole(url: String, headers: Map<String, String>, dest: File, total: Long?, onBytes: suspend (Long) -> Unit) {
        execute(request(url, headers, null)).use { r ->
            check(r)
            val body = r.body ?: throw IOException("استجابة فارغة من المصدر")
            var received = 0L
            body.byteStream().use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        received += n
                        if (received > (total ?: MAX_UNKNOWN_SIZE_BYTES)) throw IOException("حجم التنزيل تجاوز المتوقع")
                        onBytes(received)
                    }
                }
            }
            val expected = total ?: body.contentLength().takeIf { it > 0 }
            if (expected != null && received != expected) throw IOException("التنزيل انقطع قبل الاكتمال ($received من $expected)")
        }
    }

    private fun request(url: String, headers: Map<String, String>, range: String?): Request =
        Request.Builder().url(url).apply {
            url.toHttpUrlOrNull()?.let { tag(Origin::class.java, Origin(it.host)) }
            headers.forEach { (k, v) -> header(k, v) }
            if (range != null) header("Range", range)
        }.build()

    /** Blocking call that is cut short the moment the coroutine is cancelled (pause/cancel must not wait out a socket timeout). */
    private suspend fun execute(request: Request): Response {
        val call = safeClient.newCall(request)
        val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
        try {
            return call.execute()
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive() // cancelled on purpose -> CancellationException, not "network error"
            throw e
        } finally {
            handle?.dispose()
        }
    }

    private fun check(r: Response) {
        if (r.isSuccessful) return
        when (r.code) {
            403, 404, 410 -> throw StreamExpiredException("انتهت صلاحية رابط التنزيل (كود ${r.code})")
            else -> throw IOException("خطأ من المصدر — كود ${r.code}")
        }
    }

    private fun parseTotal(contentRange: String?): Long? =
        contentRange?.substringAfterLast('/')?.trim()?.toLongOrNull()?.takeIf { it > 0 }

    private companion object {
        const val CHUNK_BYTES = 4L * 1024 * 1024
        /** When the server never states a size, refuse to write more than this (a runaway/hostile stream must not fill the phone). */
        const val MAX_UNKNOWN_SIZE_BYTES = 8L * 1024 * 1024 * 1024
        val NEUTRAL_HEADERS = setOf("host", "connection", "accept-encoding", "user-agent", "range", "accept", "accept-language", "content-length")
    }
}
