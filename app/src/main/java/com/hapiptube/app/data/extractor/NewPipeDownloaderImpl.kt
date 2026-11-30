package com.hapiptube.app.data.extractor

import okhttp3.OkHttpClient
import okhttp3.Request as OkRequest
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NewPipeRequest
import org.schabi.newpipe.extractor.downloader.Response as NewPipeResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * NewPipeExtractor requires the host app to supply its own HTTP transport (it has no network
 * code of its own) — this is that transport, backed by OkHttp since we already depend on it.
 *
 * Registered once via NewPipe.init(NewPipeDownloaderImpl()) in HapipTubeApp.onCreate().
 */
class NewPipeDownloaderImpl : Downloader() {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: NewPipeRequest): NewPipeResponse {
        val method = request.httpMethod()
        val builder = OkRequest.Builder().url(request.url())

        // NewPipeExtractor does not always set a User-Agent itself; several services reject
        // requests without one, so a browser-like default is applied first and any header the
        // extractor sets explicitly replaces it below.
        builder.header("User-Agent", DEFAULT_USER_AGENT)
        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { value -> builder.addHeader(name, value) }
        }

        val data = request.dataToSend()
        val body = data?.toRequestBody()

        when (method) {
            "GET" -> builder.get()
            "HEAD" -> builder.head()
            // OkHttp throws IllegalArgumentException for POST/PUT/PATCH with a null body, so a
            // body-less request of those types gets an empty body instead of crashing.
            else -> builder.method(method, body ?: ByteArray(0).toRequestBody())
        }

        client.newCall(builder.build()).execute().use { response ->
            // 429 = the service is asking for a captcha / rate limiting us. NewPipeExtractor
            // expects this exact exception type (it is part of the Downloader contract).
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            }

            val bodyString = response.body?.string().orEmpty()
            val headers: Map<String, List<String>> = response.headers.toMultimap()

            return NewPipeResponse(
                response.code,
                response.message,
                headers,
                bodyString,
                response.request.url.toString()
            )
        }
    }

    private companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0"
    }
}
