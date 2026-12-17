package com.hapiptube.app.ui.screens

import com.hapiptube.app.ui.design.HapipButton
import com.hapiptube.app.ui.design.HapipOutlinedButton

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hapiptube.app.data.engine.EngineCookies
import com.hapiptube.app.ui.theme.Hapip

/** Settings > Privacy > "حسابات المواقع": optional, one-time sign-in so private/age-limited posts can be downloaded (Batch 2b). */
internal fun LazyListScope.accountsSection() {
    group("حسابات المواقع (اختياري)")
    item { AccountsCard() }
}

@Composable
private fun AccountsCard() {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }       // bumps to re-read the signed-in state
    var login by remember { mutableStateOf<EngineCookies.Platform?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "لا تحتاجه للفيديوهات العامة. سجّل دخولك مرة واحدة لو أردت تنزيل ما يظهر لحسابك فقط. " +
                "تُحفظ الجلسة داخل التطبيق فقط ولا تُرسل لأي جهة، ويمكنك الخروج في أي وقت.",
            color = Hapip.extras.palette.muted
        )
        @Suppress("UNUSED_EXPRESSION") version
        EngineCookies.platforms.forEach { p ->
            val signedIn = EngineCookies.isSignedIn(context, p)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(p.name + if (signedIn) "  ✔ مسجَّل" else "", Modifier.weight(1f).padding(top = 10.dp))
                if (signedIn) {
                    HapipOutlinedButton(onClick = { EngineCookies.signOut(context, p); version++; message = "تم الخروج من ${p.name}" }) { Text("خروج") }
                } else {
                    HapipButton(onClick = { login = p }) { Text("تسجيل الدخول") }
                }
            }
        }
        message?.let { Text(it) }
    }

    login?.let { p ->
        LoginDialog(p, onDone = { saved ->
            login = null
            version++
            message = if (saved > 0) "تم حفظ الدخول إلى ${p.name}" else "لم يُحفظ شيء. تأكد أنك سجّلت الدخول ثم اضغط «تم»"
        }, onCancel = { login = null })
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LoginDialog(platform: EngineCookies.Platform, onDone: (Int) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { webView?.apply { stopLoading(); destroy() } } }

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HapipOutlinedButton(onClick = onCancel) { Text("إلغاء") }
                    HapipButton(onClick = { onDone(EngineCookies.saveFromWebView(context, platform)) }, modifier = Modifier.weight(1f)) {
                        Text(if (loading) "…" else "تم تسجيل الدخول")
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            settings.javaScriptEnabled = true      // sign-in pages cannot work without it
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    // Only web pages: never hand the user to another app (fb://, intent://, market://).
                                    val scheme = request.url.scheme?.lowercase()
                                    return scheme != "http" && scheme != "https"
                                }
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { loading = true }
                                override fun onPageFinished(view: WebView?, url: String?) { loading = false }
                            }
                            webView = this
                            loadUrl(platform.loginUrl)
                        }
                    }
                )
            }
        }
    }
}
