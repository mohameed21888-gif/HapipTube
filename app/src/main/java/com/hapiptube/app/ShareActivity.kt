package com.hapiptube.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hapiptube.app.data.sources.LinkExtractor
import com.hapiptube.app.ui.components.QualitySheet
import com.hapiptube.app.ui.design.ShareMode
import com.hapiptube.app.ui.design.UiSettings
import com.hapiptube.app.ui.theme.HapipTubeTheme

/**
 * Receives "Share > HapipTube" and the Quick Settings tile. Translucent: the quality sheet appears OVER the app the
 * user came from, the download runs in the background (WorkManager) and this window closes. If the user prefers the
 * full app (setting), the link is handed to MainActivity instead.
 */
class ShareActivity : ComponentActivity() {

    companion object {
        /** Sent by the tile: read the clipboard (allowed now: this window is in front and focused) and offer its link. */
        const val ACTION_PASTE_LINK = "com.hapiptube.app.action.PASTE_LINK"
    }

    private var url by mutableStateOf<String?>(null)
    private var pasteChecked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UiSettings.init(this)
        handle(intent)

        setContent {
            HapipTubeTheme {
                url?.let { link ->
                    QualitySheet(
                        url = link,
                        onDismiss = { finish() },
                        onResult = { Toast.makeText(applicationContext, it, Toast.LENGTH_LONG).show() }
                    )
                }
            }
        }
    }

    // launchMode="singleInstance": a second share (or tile tap) while this window is still alive arrives here, not in onCreate.
    // Without this the new link was silently ignored.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        url = null
        pasteChecked = false
        handle(intent)
        if (intent.action == ACTION_PASTE_LINK && hasWindowFocus()) readClipboardAndShow()
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                val link = LinkExtractor.firstUrl(intent.getStringExtra(Intent.EXTRA_TEXT))
                if (link == null) {
                    Toast.makeText(this, "لم نجد رابطًا في ما شاركتَه", Toast.LENGTH_SHORT).show()
                    finish(); return
                }
                if (UiSettings.share.value == ShareMode.SCREEN) {
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        action = Intent.ACTION_SEND
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, link)
                    })
                    finish(); return
                }
                url = link
            }
            // The clipboard can only be read once this window has focus: see onWindowFocusChanged.
            ACTION_PASTE_LINK -> Unit
            // Any other way of starting this (explicit intent from another app): never leave an invisible window over the screen.
            else -> finish()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || pasteChecked || intent?.action != ACTION_PASTE_LINK) return
        readClipboardAndShow()
    }

    private fun readClipboardAndShow() {
        pasteChecked = true
        val clip = try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        } catch (e: Exception) {
            null
        }
        val link = LinkExtractor.firstUrl(clip)
        if (link == null) {
            Toast.makeText(this, "لا يوجد رابط منسوخ. انسخ رابط فيديو ثم اضغط الأيقونة", Toast.LENGTH_LONG).show()
            finish()
        } else {
            url = link
        }
    }
}
