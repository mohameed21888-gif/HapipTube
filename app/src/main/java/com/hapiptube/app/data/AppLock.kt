package com.hapiptube.app.data

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent

/**
 * D-016 item 14: optional app lock. It reuses the phone's own screen lock (PIN / pattern / password / fingerprint) through
 * the system's "confirm device credential" screen, so no extra library is needed and no secret is stored by the app.
 * Off by default. Needs a screen lock to be set on the phone.
 */
object AppLock {
    private const val PREFS = "app_lock"
    private const val KEY = "enabled"
    /** After leaving the app for longer than this, the lock asks again. */
    const val RELOCK_AFTER_MS = 30_000L

    fun isDeviceSecure(context: Context): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false) && isDeviceSecure(context)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
    }

    /** The system screen that asks for the phone's lock, or null if the phone has none. */
    fun confirmIntent(context: Context): Intent? {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return null
        @Suppress("DEPRECATION")
        return km.createConfirmDeviceCredentialIntent("HapipTube", "أكّد هويتك لفتح التطبيق")
    }
}
