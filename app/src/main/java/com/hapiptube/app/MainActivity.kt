package com.hapiptube.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.app.Activity
import kotlinx.coroutines.launch
import android.os.SystemClock
import com.hapiptube.app.data.AppLock
import com.hapiptube.app.data.sources.LinkExtractor
import com.hapiptube.app.data.sources.SharedLinkInbox
import com.hapiptube.app.ui.AppShell
import com.hapiptube.app.ui.design.UiSettings
import com.hapiptube.app.data.sources.ClipboardLinkInbox
import android.content.ClipboardManager
import android.content.Context
import com.hapiptube.app.ui.theme.HapipTubeTheme

class MainActivity : ComponentActivity() {

    // Android 13+ requires a runtime grant before download notifications are shown. Without it the
    // foreground service still runs, but silently (no progress notification). A refusal is fine: no nagging.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Android 7-9 (API 24-28): saving into the public Movies/Music folders needs this runtime grant. Without it
    // downloads stay in the app's private folder (the Downloads screen says so). Android 10+ never asks.
    private val storagePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Optional app lock (see AppLock). `locked` hides the whole UI; `authing` stops the unlock screen's own
    // stop/start cycle from being mistaken for "the user came back after a while".
    private val locked = mutableStateOf(false)
    private var authing = false
    private var lastStopAt = 0L

    private val unlockLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            authing = false
            if (result.resultCode == Activity.RESULT_OK) locked.value = false
        }

    private fun askToUnlock() {
        if (authing) return
        val intent = AppLock.confirmIntent(this)
        if (intent == null) { locked.value = false; return }
        authing = true
        try { unlockLauncher.launch(intent) } catch (e: Exception) { authing = false; locked.value = false }
    }

    override fun onStart() {
        super.onStart()
        if (!AppLock.enabled(this)) { locked.value = false; return }
        if (!authing && lastStopAt != 0L && SystemClock.elapsedRealtime() - lastStopAt > AppLock.RELOCK_AFTER_MS) locked.value = true
        if (locked.value) askToUnlock()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        locked.value = AppLock.enabled(this)
        UiSettings.init(this)
        com.hapiptube.app.data.download.QuickNotification.sync(this)
        requestNotificationPermissionIfNeeded()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try { com.hapiptube.app.data.download.DownloadRepository.getInstance(applicationContext).recoverInterrupted() } catch (e: Exception) { }
        }
        requestLegacyStoragePermissionIfNeeded()
        // Only on a fresh start: after rotation/process restore the same intent is redelivered and would re-fill the field.
        if (savedInstanceState == null) handleIncomingIntent(intent)
        setContent {
            HapipTubeTheme {
                if (locked.value) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("التطبيق مقفل")
                        Button(onClick = { askToUnlock() }, modifier = Modifier.padding(top = 16.dp)) { Text("فتح") }
                    }
                } else {
                    AppShell()
                }
            }
        }
    }

    // Leaving the app while a video plays in the full-screen player shrinks it into a picture-in-picture window.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (com.hapiptube.app.player.PipState.eligible) com.hapiptube.app.player.PipState.enter(this)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        com.hapiptube.app.player.PipState.setInPip(isInPictureInPictureMode)
    }

    // Launcher-icon changes made in Settings are applied once the user leaves the app (see IconSwitcher).
    override fun onStop() {
        super.onStop()
        lastStopAt = SystemClock.elapsedRealtime()
        com.hapiptube.app.ui.design.IconSwitcher.applyChosen(this)
    }

    // A copied link is offered only while HapipTube is in front and focused (Android 10+ blocks background clipboard
    // reads, and we would not want to anyway). It is a dismissible suggestion on Home; nothing downloads by itself.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !UiSettings.clipboardDetect.value) return
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return
            if (clip.itemCount == 0 || clip.description?.hasMimeType("text/*") != true) return
            LinkExtractor.firstUrl(clip.getItemAt(0).coerceToText(this)?.toString())?.let { ClipboardLinkInbox.offer(it) }
        } catch (e: Exception) {
            // Clipboard unavailable: simply no suggestion.
        }
    }

    // launchMode="singleTop": sharing while the app is open arrives here instead of creating a second Activity.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        // A video / audio file opened with HapipTube from another app plays in the player.
        if (intent?.action == Intent.ACTION_VIEW) {
            val data = intent.data
            val type = intent.type ?: data?.let { try { contentResolver.getType(it) } catch (e: Exception) { null } }
            val isMedia = type?.startsWith("video/") == true || type?.startsWith("audio/") == true
            if (data != null && isMedia && (data.scheme == "content" || data.scheme == "file")) {
                // Keep read access after this task ends, when the provider allows it (otherwise playback works while the app stays open).
                try { contentResolver.takePersistableUriPermission(data, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { /* not offered */ }
                com.hapiptube.app.player.PlayerConnection.getInstance(this).playUri(data, displayNameOf(data))
                com.hapiptube.app.data.sources.OpenPlayerInbox.request()
                return
            }
        }
        if (intent?.action == com.hapiptube.app.data.sources.OpenPlayerInbox.ACTION) {
            com.hapiptube.app.data.sources.OpenPlayerInbox.request()
            return
        }
        val link = when (intent?.action) {
            Intent.ACTION_SEND -> LinkExtractor.firstUrl(intent.getStringExtra(Intent.EXTRA_TEXT))
            // Any app can send a VIEW intent with any scheme (file:, content:, intent:...): only web links are accepted.
            Intent.ACTION_VIEW -> LinkExtractor.firstUrl(intent.dataString)
            else -> null
        }
        if (link != null) SharedLinkInbox.offer(link)
        if (intent?.action == com.hapiptube.app.data.download.DownloadNotifications.ACTION_OPEN_DOWNLOADS) {
            com.hapiptube.app.data.sources.OpenDownloadsInbox.request()
        }
    }

    /** Best-effort file name for a content Uri (shown as the title); null when the provider does not say. */
    private fun displayNameOf(uri: android.net.Uri): String? = try {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment
    } catch (e: Exception) { uri.lastPathSegment }

    private fun requestLegacyStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
