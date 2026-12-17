package com.hapiptube.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.hapiptube.app.data.download.DownloadRepository
import com.hapiptube.app.data.extractor.DirectMedia
import com.hapiptube.app.data.sources.SourceRegistry
import com.hapiptube.app.ui.components.QualitySheet
import com.hapiptube.app.ui.design.HapipButton
import com.hapiptube.app.ui.design.HapipOutlinedButton
import com.hapiptube.app.ui.theme.Hapip
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.net.URI
import java.net.URLEncoder

/** The browser remembers its last page while the user visits other tabs (the tab's UI is rebuilt each time). */
private object BrowserMemory {
    var lastUrl: String = "https://m.youtube.com"
}

private data class Shortcut(val name: String, val url: String)

private val SHORTCUTS = listOf(
    Shortcut("يوتيوب", "https://m.youtube.com"),
    Shortcut("فيسبوك", "https://m.facebook.com"),
    Shortcut("إنستجرام", "https://www.instagram.com"),
    Shortcut("تيك توك", "https://www.tiktok.com"),
    Shortcut("X", "https://x.com")
)

/** A media file link seen while the page loaded. */
private data class FoundMedia(val url: String, val headers: Map<String, String>)

/** Words become a YouTube search; anything that looks like an address becomes a link; only http(s) is ever loaded. */
private fun toUrl(input: String): String? {
    val t = input.trim()
    if (t.isEmpty()) return null
    val lower = t.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) return t
    if (" " !in t && "." in t && !t.startsWith(".")) return "https://$t"
    return "https://m.youtube.com/results?search_query=" + URLEncoder.encode(t, "UTF-8")
}

private fun hostOf(url: String): String? = try { URI(url).host?.lowercase() } catch (e: Exception) { null }

private fun looksLikeMediaFile(url: String): Boolean {
    val lower = url.lowercase()
    if (!(lower.startsWith("http://") || lower.startsWith("https://"))) return false
    val host = hostOf(url) ?: return false
    if (host.endsWith("googlevideo.com")) return false // YouTube streams are handled by the extractor, not as raw files
    val path = try { URI(url).path.orEmpty().lowercase() } catch (e: Exception) { return false }
    if (path.endsWith(".m3u8") || path.endsWith(".mpd")) return false // streaming playlists are not single files
    val ext = path.substringAfterLast('.', "")
    return ext in DirectMedia.DOWNLOADABLE_EXTENSIONS
}

/**
 * In-app browser (D-023, re-enabled by the owner in D-041). A locked-down WebView: no JavaScript bridge, no file or content
 * access, no mixed content, no third-party cookies, and only http/https pages. The download button opens the quality sheet when
 * the page belongs to a supported source, otherwise it offers the media files the page loaded.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(onPlayStarted: () -> Unit = {}) {
    val context = LocalContext.current
    val repository = DownloadRepository.getInstance(context)
    val scope = rememberCoroutineScope()

    var address by remember { mutableStateOf(BrowserMemory.lastUrl) }
    var currentUrl by remember { mutableStateOf(BrowserMemory.lastUrl) }
    var progress by remember { mutableStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val found = remember { mutableStateListOf<FoundMedia>() }
    var sheetUrl by remember { mutableStateOf<String?>(null) }
    var pickOpen by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = canBack) { webView?.goBack() }
    DisposableEffect(Unit) {
        onDispose {
            webView?.let { w ->
                w.stopLoading()
                (w.parent as? ViewGroup)?.removeView(w)
                w.destroy()
            }
            webView = null
        }
    }

    fun go(input: String) {
        val u = toUrl(input) ?: return
        found.clear()
        webView?.loadUrl(u)
    }

    /** Looks for <video>/<audio>/<source> links the page itself shows (no JavaScript bridge: the result comes back as plain text). */
    fun scanPage(then: () -> Unit) {
        val w = webView ?: return then()
        w.evaluateJavascript(
            "(function(){var r=[];document.querySelectorAll('video,audio,source').forEach(function(e){var s=e.currentSrc||e.src;if(s)r.push(s);});return JSON.stringify(r);})()"
        ) { raw ->
            try {
                // evaluateJavascript returns a JSON-quoted string; unwrap the quoting, then parse the array.
                val inner = org.json.JSONTokener(raw ?: "null").nextValue() as? String
                if (inner != null) {
                    val arr = JSONArray(inner)
                    for (i in 0 until arr.length()) {
                        val u = arr.getString(i)
                        if (looksLikeMediaFile(u) && found.none { it.url == u }) {
                            found += FoundMedia(u, headersFor(u, w))
                        }
                    }
                }
            } catch (e: Exception) {
                // a page that blocks the query simply contributes nothing
            }
            then()
        }
    }

    fun onDownload() {
        val page = currentUrl
        val source = SourceRegistry.forUrl(page)
        // A site's home or search page has no single video to fetch; only deeper pages go to the quality sheet.
        val deepPage = try { URI(page).let { (it.path.orEmpty().length > 1 && !it.path.orEmpty().startsWith("/results")) } } catch (e: Exception) { false }
        if (source != null && source.supported && deepPage) { sheetUrl = page; return }
        scanPage {
            if (found.isEmpty()) message = "لم أجد ملف وسائط في هذه الصفحة. شغّل الفيديو أولًا ثم اضغط تنزيل."
            else pickOpen = true
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { webView?.goBack() }, enabled = canBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع") }
            IconButton(onClick = { webView?.goForward() }, enabled = canForward) { Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "أمام") }
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                singleLine = true,
                placeholder = { Text("ابحث أو الصق رابطًا") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go(address) }),
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { webView?.reload() }) { Icon(Icons.Filled.Refresh, contentDescription = "تحديث") }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SHORTCUTS.forEach { s -> FilterChip(selected = false, onClick = { go(s.url) }, label = { Text(s.name) }) }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        } else {
            Spacer(Modifier.height(4.dp))
        }
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true       // most video pages do not work without it; there is no JavaScript bridge
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.setSupportMultipleWindows(false)
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webChromeClient = object : android.webkit.WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            // Only web pages: never hand the user to another app (intent://, market://, fb://).
                            val scheme = request.url.scheme?.lowercase()
                            return scheme != "http" && scheme != "https"
                        }

                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val u = request.url.toString()
                            if (looksLikeMediaFile(u)) {
                                // Runs on a background thread: hand the result to the main thread.
                                view.post { if (found.none { it.url == u }) found += FoundMedia(u, headersFor(u, view)) }
                            }
                            return null // never alters the request
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                            url?.let { currentUrl = it; address = it; BrowserMemory.lastUrl = it }
                            found.clear()
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            canBack = view.canGoBack()
                            canForward = view.canGoForward()
                            url?.let { currentUrl = it; address = it; BrowserMemory.lastUrl = it }
                        }
                    }
                    webView = this
                    loadUrl(BrowserMemory.lastUrl)
                }
            }
        )
        HapipButton(
            onClick = { onDownload() },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Icon(Icons.Filled.Download, contentDescription = null)
            Spacer(Modifier.padding(horizontal = 4.dp))
            Text("تنزيل من هذه الصفحة")
        }
        message?.let { Text(it, color = Hapip.extras.palette.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        Spacer(Modifier.height(96.dp)) // room for the floating navigation
    }

    sheetUrl?.let { url ->
        QualitySheet(url = url, onDismiss = { sheetUrl = null }, onResult = { message = it }, onPlayStarted = onPlayStarted)
    }

    if (pickOpen) {
        AlertDialog(
            onDismissRequest = { pickOpen = false },
            title = { Text("ملفات وجدتها في الصفحة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    found.take(8).forEach { m ->
                        HapipOutlinedButton(
                            onClick = {
                                pickOpen = false
                                scope.launch {
                                    repository.enqueueDirect(currentUrl, m.url, titleFrom(m.url), m.headers)
                                    message = "بدأ التنزيل. تابعه من تبويب التنزيلات."
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(titleFrom(m.url) + " · " + DirectMedia.extensionOf(m.url).uppercase(), maxLines = 1) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickOpen = false }) { Text("إغلاق") } }
        )
    }
}

private fun titleFrom(url: String): String {
    val name = try { URI(url).path.orEmpty().substringAfterLast('/') } catch (e: Exception) { "" }
    return name.substringBeforeLast('.').ifBlank { hostOf(url) ?: "ملف" }
}

/** Headers the page's own player would send: its page as Referer, the browser's User-Agent, and cookies of the SAME site only. */
private fun headersFor(mediaUrl: String, view: WebView): Map<String, String> {
    val h = LinkedHashMap<String, String>()
    view.url?.let { h["Referer"] = it }
    h["User-Agent"] = view.settings.userAgentString
    val cookie = try { CookieManager.getInstance().getCookie(mediaUrl) } catch (e: Exception) { null }
    if (!cookie.isNullOrBlank()) h["Cookie"] = cookie
    return h
}
