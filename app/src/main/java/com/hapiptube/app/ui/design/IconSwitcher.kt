package com.hapiptube.app.ui.design

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** The two launcher icons (D-022). Each is an <activity-alias> in the manifest; exactly one is enabled at a time. */
enum class AppIcon(val storageId: String, val arabicName: String, val aliasName: String) {
    H("h", "حرف H مجسّم بزر تشغيل (الافتراضي)", ".LauncherH"),
    PLAY("play", "مثلث تشغيل بسهم تنزيل", ".LauncherPlay");

    companion object {
        fun from(id: String?): AppIcon = entries.firstOrNull { it.storageId == id } ?: H
    }
}

/**
 * Changing the enabled alias can make some launchers restart or briefly drop the home-screen shortcut, so the switch is
 * only chosen in Settings and applied when the user leaves the app (MainActivity.onStop), as agreed in D-022.
 */
object IconSwitcher {
    private const val PREFS = "ui_settings"

    fun chosen(context: Context): AppIcon =
        AppIcon.from(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("icon", null))

    fun choose(context: Context, icon: AppIcon) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("icon", icon.storageId).apply()
    }

    /** Idempotent: enables the chosen alias first, then disables the other, so there is never a moment with no launcher entry. */
    fun applyChosen(context: Context) {
        try {
            val pm = context.packageManager
            val wanted = chosen(context)
            fun component(icon: AppIcon) = ComponentName(context.packageName, context.packageName + icon.aliasName)
            fun enabled(icon: AppIcon) = pm.getComponentEnabledSetting(component(icon)).let {
                it == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                    (it == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && icon == AppIcon.H)
            }
            if (enabled(wanted) && AppIcon.entries.filter { it != wanted }.none { enabled(it) }) return
            pm.setComponentEnabledSetting(component(wanted), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            AppIcon.entries.filter { it != wanted }.forEach {
                pm.setComponentEnabledSetting(component(it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        } catch (e: Exception) {
            // The launcher entry stays as it was; nothing else depends on it.
        }
    }
}
