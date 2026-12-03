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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UiSettings.init(this)
        com.hapiptube.app.data.download.QuickNotification.sync(this)
        requestNotificationPermissionIfNeeded()
        requestLegacyStoragePermissionIfNeeded()
        // Only on a fresh start: after rotation/process restore the same intent is redelivered and would re-fill the field.
        if (savedInstanceState == null) handleIncomingIntent(intent)
        setContent {
            HapipTubeTheme {
                AppShell()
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
        val link = when (intent?.action) {
            Intent.ACTION_SEND -> LinkExtractor.firstUrl(intent.getStringExtra(Intent.EXTRA_TEXT))
            // Any app can send a VIEW intent with any scheme (file:, content:, intent:...): only web links are accepted.
            Intent.ACTION_VIEW -> LinkExtractor.firstUrl(intent.dataString)
            else -> null
        }
        if (link != null) SharedLinkInbox.offer(link)
    }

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
