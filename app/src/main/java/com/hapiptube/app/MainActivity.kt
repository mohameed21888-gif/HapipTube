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
import com.hapiptube.app.ui.screens.HomeScreen
import com.hapiptube.app.ui.theme.HapipTubeTheme

class MainActivity : ComponentActivity() {

    // Android 13+ requires a runtime grant before download notifications are shown. Without it the
    // foreground service still runs, but silently (no progress notification). A refusal is fine: no nagging.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        // Only on a fresh start: after rotation/process restore the same intent is redelivered and would re-fill the field.
        if (savedInstanceState == null) handleIncomingIntent(intent)
        setContent {
            HapipTubeTheme {
                HomeScreen()
            }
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
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
        if (link != null) SharedLinkInbox.offer(link)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
