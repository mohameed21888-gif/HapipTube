package com.hapiptube.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import com.hapiptube.app.data.sources.SourceRegistry
import com.hapiptube.app.ui.components.QualitySheet
import com.hapiptube.app.ui.theme.Hapip
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONTokener
import java.net.URI
import java.net.URLEncoder

/** Remembers the last page so switching tabs does not lose the user's place. */
private object BrowserMemory { var lastUrl: String = "" }

private val MEDIA_EXT = listOf(".mp4", ".m4v", ".webm", ".mp3", ".m4a", ".aac", ".ogg", ".opus")
private val QUICK_SITES = listOf(
    "يوتيوب" to "https://m.youtube.com/",
    "تيك توك" to "https://www.tiktok.com/",
    "إنستجرام" to "https://www.instagram.com/",
    "فيسبوك" to "https://m.facebook.com/",
    "X" to "https://x.com/",
    "ساوندكلاود" to "https://m.soundcloud.com/"
)

private const val SNIFF_JS =
    "(function(){var r=[];document.querySelectorAll('video,audio,source').forEach(function(e){var s=e.currentSrc||e.src;if(s)r.push(s)});return JSON.stringify(r)})()"

/** Turns whatever was typed into a loadable address: a link, a bare domain, or a YouTube search. */
private fun toAddress(input: String): String {
    val t = input.trim()
    if (t.startsWith("http://") || t.startsWith("https://")) return t
    if (!t.contains(' ') && t.contains('.')) return "https://$t"
    return "https://m.youtube.com/results?search_query=" + URLEncoder.encode(t, "UTF-8")
}

private fun looksLikeMedia(url: String): Boolean {
    val u = try { URI(url) } catch (e: Exception) { return false }
    if (u.scheme != "http" && u.scheme != "https") return false
    val host = u.host?.lowercase() ?: return false
    if (host.endsWith("googlevideo.com")) return false // YouTube is downloaded through its page (quality picker + merge)
    val path = u.path?.lowercase() ?: return false
    return MEDIA_EXT.any { path.endsWith(it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserTab() {
    val context = LocalContext.current
    val repository = DownloadRepository.getInstance(context)
    val scope = rememberCoroutineScope()
    val main = remember { Handler(Looper.getMainLooper()) }

    var address by remember { mutableStateOf(BrowserMemory.lastUrl) }
    var currentUrl by remember { mutableStateOf(BrowserMemory.lastUrl) }
    var pageTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    val sniffed = remember { mutableStateListOf<String>() }
    var sheetUrl by remember { mutableStateOf<String?>(null) }
    var filesSheet by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun addSniffed(url: String) {
        if (looksLikeMedia(url) && url !in sniffed && sniffed.size < 30) sniffed.add(url)
    }

    // Bumped when the WebView's renderer process dies: the dead instance is unusable and must be replaced.
    var webViewKey by remember { mutableIntStateOf(0) }
    val webView = remember(webViewKey) {
        WebView(context).apply {
            // Hardened: no JS bridge to the app, no file/content access, no mixed content, no third-party cookies.
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
                setSupportMultipleWindows(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                mediaPlaybackRequiresUserGesture = true
                setGeolocationEnabled(false)
                builtInZoomControls = false
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                override fun onReceivedTitle(view: WebView, title: String?) { pageTitle = title.orEmpty() }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val scheme = request.url.scheme?.lowercase()
                    return scheme != "http" && scheme != "https" // intent:, market:, file: ... never leave the page sandbox
                }
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    sniffed.clear(); currentUrl = url; address = url; BrowserMemory.lastUrl = url
                }
                override fun onPageFinished(view: WebView, url: String) {
                    canBack = view.canGoBack(); canForward = view.canGoForward()
                    view.evaluateJavascript(SNIFF_JS) { raw ->
                        try {
                            val s = JSONTokener(raw ?: return@evaluateJavascript).nextValue() as? String ?: return@evaluateJavascript
                            val arr = JSONArray(s)
                            for (i in 0 until arr.length()) addSniffed(arr.getString(i))
                        } catch (e: Exception) { /* page gave something odd: ignore */ }
                    }
                }
                // Without this override Android kills the whole app when the page's renderer process dies (low memory).
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    main.post {
                        message = "توقفت صفحة المتصفح فجأة، أُعيد تشغيل المتصفح"
                        canBack = false; canForward = false; progress = 0
                        webViewKey++
                    }
                    return true
                }
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val u = request.url.toString()
                    if (looksLikeMedia(u)) main.post { addSniffed(u) } // runs on a worker thread: hop to main before touching state
                    return null
                }
            }
        }
    }

    DisposableEffect(webView) {
        webView.onResume()
        if (BrowserMemory.lastUrl.isNotEmpty() && webView.url == null) webView.loadUrl(BrowserMemory.lastUrl)
        onDispose { webView.onPause(); webView.stopLoading(); webView.destroy() }
    }

    BackHandler(enabled = canBack) { webView.goBack() }

    fun go(input: String) { if (input.isNotBlank()) webView.loadUrl(toAddress(input)) }

    val pageSupported = SourceRegistry.forUrl(currentUrl)?.supported == true
    val showDownload = pageSupported || sniffed.isNotEmpty()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { webView.goBack() }, enabled = canBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع") }
                IconButton(onClick = { webView.goForward() }, enabled = canForward) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "للأمام") }
                OutlinedTextField(
                    value = address, onValueChange = { address = it },
                    modifier = Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("اكتب رابطًا أو كلمة بحث") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { go(address) })
                )
                IconButton(onClick = { if (currentUrl.isEmpty()) go(address) else webView.reload() }) { Icon(Icons.Filled.Refresh, "تحديث") }
            }
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())

            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(webViewKey) { AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize()) }
                if (currentUrl.isEmpty()) {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("المتصفح الداخلي", style = MaterialTheme.typography.titleLarge)
                        Text("افتح موقعًا، وعندما يظهر فيديو قابل للتنزيل سيظهر زر التنزيل.", color = Hapip.extras.palette.muted)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(QUICK_SITES) { (name, link) -> AssistChip(onClick = { go(link) }, label = { Text(name) }) }
                        }
                    }
                }
                message?.let {
                    Text(it, modifier = Modifier.align(Alignment.TopCenter).padding(8.dp).clickable { message = null },
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        if (showDownload) {
            ExtendedFloatingActionButton(
                onClick = { if (pageSupported) sheetUrl = currentUrl else filesSheet = true },
                icon = { Icon(Icons.Filled.Download, null) },
                text = { Text(if (pageSupported) "تنزيل" else "تنزيل (${sniffed.size})") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 96.dp)
            )
        }
    }

    sheetUrl?.let { url ->
        QualitySheet(url = url, onDismiss = { sheetUrl = null }, onResult = { message = it })
    }

    if (filesSheet) {
        ModalBottomSheet(onDismissRequest = { filesSheet = false }, sheetState = rememberModalBottomSheetState()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ملفات اكتُشفت في الصفحة", style = MaterialTheme.typography.titleMedium)
                sniffed.toList().forEach { file ->
                    val name = try { URI(file).path.substringAfterLast('/').ifBlank { file } } catch (e: Exception) { file }
                    val host = try { URI(file).host.orEmpty() } catch (e: Exception) { "" }
                    Column(Modifier.fillMaxWidth().clickable {
                        val headers = LinkedHashMap<String, String>()
                        headers["User-Agent"] = webView.settings.userAgentString
                        headers["Referer"] = currentUrl
                        CookieManager.getInstance().getCookie(file)?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
                        scope.launch {
                            repository.enqueueDirect(currentUrl, file, pageTitle.ifBlank { null }, headers)
                            message = "أُضيف إلى قائمة التنزيل"
                            filesSheet = false
                        }
                    }.padding(vertical = 6.dp)) {
                        Text(name, maxLines = 1)
                        Text(host, color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("بعض المواقع تحمي ملفاتها، وقد يفشل التنزيل منها.", color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
