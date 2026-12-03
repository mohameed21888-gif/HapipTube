package com.hapiptube.app.data.connectors

import com.hapiptube.app.data.extractor.MediaExtractorAdapter.ExtractionFailedException
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.ResolvedMedia
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Runs a [Connector]'s recipe. The vocabulary is fixed and small on purpose (this file IS the security boundary):
 *
 *  - `http`      GET a page/JSON (https only, host must be in the connector's allowedHosts, cookies kept for this run)
 *  - `rematch`   regex over a text variable, capture groups -> variables
 *  - `extract`   one capture group of a regex -> text variable (optionally JSON-unescaped)
 *  - `json`      regex capture parsed as JSON -> JSON variable
 *  - `transform` whitelisted helpers: x_syndication_token, url_decode
 *
 * Templates `{var}` / `{var.path[0]}` are filled from variables. The result section lists candidate media files.
 * Nothing here evaluates code from the connector, and no network access outside allowedHosts is possible.
 */
class ConnectorEngine(baseClient: OkHttpClient = defaultClient()) {

    private val client = baseClient

    companion object {
        const val UA_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val UA_MOBILE = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val MAX_PAGE_BYTES = 6L * 1024 * 1024
        private const val MAX_STEPS = 24
        private const val MAX_CANDIDATES = 20

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /** Per-run cookie store: platforms often hand out a session cookie that the media server then requires. */
    private class RunCookies : CookieJar {
        private val all = ArrayList<Cookie>()
        @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { c -> all.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }; all.add(c) }
        }
        @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> = all.filter { it.matches(url) }
        fun headerFor(url: HttpUrl): String? =
            loadForRequest(url).takeIf { it.isNotEmpty() }?.joinToString("; ") { "${it.name}=${it.value}" }
    }

    suspend fun run(connector: Connector, inputUrl: String): ResolvedMedia = withContext(Dispatchers.IO) {
        try {
            execute(connector, inputUrl)
        } catch (e: ExtractionFailedException) {
            throw e
        } catch (e: IOException) {
            throw e // network problem: the caller retries / tells the user to check the connection
        } catch (e: Exception) {
            throw ExtractionFailedException("تعذّر تنفيذ موصّل ${connector.displayName}", e)
        }
    }

    private fun execute(c: Connector, inputUrl: String): ResolvedMedia {
        val vars = HashMap<String, Any?>()
        // The recipe's allowedHosts are https-only, so an http:// link is upgraded instead of being refused.
        vars["url"] = inputUrl.trim().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        val m = c.match.find(inputUrl) ?: throw ExtractionFailedException("الرابط لا يطابق ${c.displayName}")
        c.groupNames.forEachIndexed { i, name -> m.groups[i + 1]?.value?.let { vars[name] = it } }

        val jar = RunCookies()
        // Redirects are followed by hand (below) so EVERY hop is checked against allowedHosts, not just the last one.
        val http = client.newBuilder().cookieJar(jar).followRedirects(false).followSslRedirects(false).build()
        var ua = UA_DESKTOP

        if (c.steps.length() > MAX_STEPS) throw ExtractionFailedException("موصّل غير صالح")
        for (i in 0 until c.steps.length()) {
            val step = c.steps.getJSONObject(i)
            when (step.getString("op")) {
                "http" -> {
                    ua = when (val u = step.optString("ua", "desktop")) { "desktop" -> UA_DESKTOP; "mobile" -> UA_MOBILE; else -> render(u, vars) }
                    val url = render(step.getString("url"), vars)
                    val httpUrl = checkedUrl(c, url)
                    val req = Request.Builder().url(httpUrl).header("User-Agent", ua).apply {
                        step.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> header(k, render(h.getString(k), vars)) } }
                    }.build()
                    fetchChecked(http, c, req).use { r ->
                        if (!r.isSuccessful) throw ExtractionFailedException("${c.displayName} رفض الطلب (كود ${r.code})")
                        val text = r.peekBody(MAX_PAGE_BYTES).string()
                        val into = step.getString("into")
                        vars[into] = if (step.optString("as", "text") == "json") parseJson(text) else text
                        step.optString("finalUrlInto").takeIf { it.isNotEmpty() }?.let { vars[it] = r.request.url.toString() }
                    }
                }
                "rematch" -> {
                    val text = textVar(vars, step.getString("from"))
                    val mm = Regex(step.getString("regex"), regexOptions(step)).find(text)
                    if (mm == null) {
                        if (!step.optBoolean("optional", false)) throw ExtractionFailedException("لم نجد البيانات المطلوبة في ${c.displayName}")
                    } else {
                        val names = step.optJSONArray("groups")
                        if (names != null) for (g in 0 until names.length()) mm.groups[g + 1]?.value?.let { vars[names.getString(g)] = it }
                    }
                }
                "extract", "json" -> {
                    val text = textVar(vars, step.getString("from"))
                    val mm = Regex(step.getString("regex"), regexOptions(step)).find(text)
                    val raw = mm?.groups?.get(step.optInt("group", 1))?.value
                    if (raw == null) {
                        if (!step.optBoolean("optional", false)) throw ExtractionFailedException("لم نجد البيانات المطلوبة في ${c.displayName}")
                    } else if (step.getString("op") == "json") {
                        vars[step.getString("into")] = parseJson(raw)
                    } else {
                        vars[step.getString("into")] = if (step.optString("unescape") == "json") unescapeJsonString(raw) else raw
                    }
                }
                "transform" -> {
                    val from = JsonPath.asText(JsonPath.read(vars, step.getString("from"))) ?: throw ExtractionFailedException("متغير مفقود")
                    vars[step.getString("into")] = when (step.getString("name")) {
                        "x_syndication_token" -> JsNumber.xSyndicationToken(from)
                        "url_decode" -> URLDecoder.decode(from, "UTF-8")
                        else -> throw ExtractionFailedException("عملية غير معروفة")
                    }
                }
                else -> throw ExtractionFailedException("خطوة غير معروفة في الموصّل")
            }
        }
        return buildResult(c, vars, jar, ua)
    }

    /** GET that follows up to 5 redirects itself, refusing any hop that is not https on an allowed host. */
    private fun fetchChecked(http: OkHttpClient, c: Connector, first: Request): okhttp3.Response {
        var req = first
        repeat(6) {
            val r = http.newCall(req).execute()
            if (!r.isRedirect) return r
            val location = r.header("Location")
            r.close()
            val next = location?.let { req.url.resolve(it) } ?: throw ExtractionFailedException("تحويل غير صالح")
            if (next.scheme != "https" || !c.isHostAllowed(next.host)) throw ExtractionFailedException("تحويل إلى موقع غير مسموح")
            req = req.newBuilder().url(next).build()
        }
        throw ExtractionFailedException("تحويلات كثيرة جدًا")
    }

    private fun buildResult(c: Connector, vars: MutableMap<String, Any?>, jar: RunCookies, ua: String): ResolvedMedia {
        val res = c.result
        val title = res.optString("title").takeIf { it.isNotEmpty() }?.let { renderOrEmpty(it, vars) }.orEmpty()
        val headerTemplates = res.optJSONObject("headers")
        val useCookies = res.optBoolean("cookies", false)

        val streams = ArrayList<StreamOption>()
        val seen = HashSet<String>()
        fun add(url: String, label: String?, height: Int) {
            if (url.isBlank() || streams.size >= MAX_CANDIDATES || !seen.add(url)) return
            val httpUrl = checkedUrl(c, url)
            val headers = LinkedHashMap<String, String>()
            headerTemplates?.keys()?.forEach { k -> headers[k] = render(headerTemplates.getString(k), vars) }
            if (useCookies) jar.headerFor(httpUrl)?.let { headers["Cookie"] = it }
            streams += StreamOption(
                label = label?.takeIf { it.isNotBlank() } ?: if (height > 0) "${height}p" else "الأصلية",
                mimeType = "video/mp4", approxSizeBytes = null, streamUrl = httpUrl.toString(),
                fileExtension = "mp4", itag = streams.size, videoOnly = false, height = height,
                userAgent = ua, headers = headers
            )
        }

        val entries = res.optJSONArray("candidates") ?: JSONArray()
        for (i in 0 until entries.length()) {
            val e = entries.getJSONObject(i)
            val each = e.optString("each")
            if (each.isEmpty()) {
                tryRender(e.optString("url"), vars)?.let { add(it, e.optString("label").takeIf { l -> l.isNotEmpty() }?.let { l -> tryRender(l, vars) }, heightOf(e, it, vars)) }
            } else {
                val list = JsonPath.read(vars, each) as? JSONArray ?: continue
                val where = e.optJSONObject("where")
                for (k in 0 until list.length()) {
                    val item = list.optJSONObject(k) ?: continue
                    if (where != null && where.keys().asSequence().any { key -> item.optString(key) != where.getString(key) }) continue
                    vars["item"] = item
                    val url = tryRender(e.getString("url"), vars) ?: continue
                    val label = e.optString("label").takeIf { it.isNotEmpty() }?.let { tryRender(it, vars) }
                    add(url, label, heightOf(e, url, vars))
                }
                vars.remove("item")
            }
        }
        if (streams.isEmpty()) throw ExtractionFailedException("لم نجد فيديو قابلًا للتنزيل في هذا الرابط (قد يكون خاصًا أو محميًا)")
        return ResolvedMedia(title = title, durationSeconds = null, videoStreams = streams, audioStreams = emptyList())
    }

    private fun heightOf(e: JSONObject, url: String, vars: Map<String, Any?>): Int {
        e.optString("height").takeIf { it.isNotEmpty() }?.let { tryRender(it, vars)?.toIntOrNull()?.let { h -> return h } }
        val rx = e.optString("heightRegex")
        if (rx.isNotEmpty()) {
            Regex(rx).find(url)?.groups?.get(e.optInt("heightGroup", 1))?.value?.toIntOrNull()?.let { return it }
        }
        return 0
    }

    private fun checkedUrl(c: Connector, url: String): HttpUrl {
        val u = url.toHttpUrlOrNull() ?: throw ExtractionFailedException("رابط غير صالح في الموصّل")
        if (u.scheme != "https") throw ExtractionFailedException("رابط غير آمن")
        if (!c.isHostAllowed(u.host)) throw ExtractionFailedException("موقع غير مسموح للموصّل: ${u.host}")
        return u
    }

    private fun regexOptions(step: JSONObject): Set<RegexOption> =
        if (step.optBoolean("dotall", false)) setOf(RegexOption.DOT_MATCHES_ALL) else emptySet()

    private fun textVar(vars: Map<String, Any?>, name: String): String =
        JsonPath.asText(JsonPath.read(vars, name)) ?: throw ExtractionFailedException("متغير مفقود: $name")

    private fun parseJson(text: String): Any {
        val t = text.trimStart()
        return if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
    }

    /** Decodes the inside of a JSON string literal (&, \/, \") found in page source. */
    private fun unescapeJsonString(raw: String): String = JSONArray("[\"$raw\"]").getString(0)

    private val TEMPLATE = Regex("\\{([^{}]+)\\}")

    private fun render(template: String, vars: Map<String, Any?>): String =
        TEMPLATE.replace(template) { m ->
            JsonPath.asText(JsonPath.read(vars, m.groupValues[1].trim())) ?: throw ExtractionFailedException("متغير مفقود: ${m.groupValues[1]}")
        }

    private fun renderOrEmpty(template: String, vars: Map<String, Any?>): String =
        TEMPLATE.replace(template) { m -> JsonPath.asText(JsonPath.read(vars, m.groupValues[1].trim())).orEmpty() }

    /** For optional candidates: a missing variable just drops that candidate instead of failing the whole recipe. */
    private fun tryRender(template: String, vars: Map<String, Any?>): String? =
        try { render(template, vars) } catch (e: ExtractionFailedException) { null }
}
