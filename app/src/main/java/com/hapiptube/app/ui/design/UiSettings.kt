package com.hapiptube.app.ui.design

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Appearance and behaviour choices, kept in SharedPreferences and exposed as StateFlows so Compose redraws the theme
 * immediately (no Activity recreation). Call [init] once per process entry point (activities); it is idempotent.
 */
object UiSettings {
    private const val PREFS = "ui_settings"
    private lateinit var prefs: SharedPreferences
    private var ready = false

    private val _design = MutableStateFlow(DesignId.AMBER)
    private val _mode = MutableStateFlow(ThemeMode.SYSTEM)
    private val _accent = MutableStateFlow<Accent?>(null)
    private val _home = MutableStateFlow(HomeMode.ALL_TRENDING)
    private val _share = MutableStateFlow(ShareMode.SHEET)
    private val _clipboard = MutableStateFlow(false)

    val design: StateFlow<DesignId> = _design
    val mode: StateFlow<ThemeMode> = _mode
    /** Null = "use the design's own default accent". */
    val accent: StateFlow<Accent?> = _accent
    val home: StateFlow<HomeMode> = _home
    val share: StateFlow<ShareMode> = _share
    /** Offer a link found on the clipboard when the app is opened (only while HapipTube is in front, never in the background). */
    val clipboardDetect: StateFlow<Boolean> = _clipboard

    @Synchronized
    fun init(context: Context) {
        if (ready) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _design.value = DesignId.from(prefs.getString("design", null))
        _mode.value = ThemeMode.from(prefs.getString("mode", null))
        _accent.value = Accent.from(prefs.getString("accent", null))
        _home.value = HomeMode.from(prefs.getInt("home", HomeMode.ALL_TRENDING.code))
        _share.value = ShareMode.from(prefs.getString("share", null))
        _clipboard.value = prefs.getBoolean("clipboard", false)
        ready = true
    }

    fun setDesign(v: DesignId) { _design.value = v; prefs.edit().putString("design", v.storageId).apply() }
    fun setMode(v: ThemeMode) { _mode.value = v; prefs.edit().putString("mode", v.storageId).apply() }
    fun setAccent(v: Accent?) { _accent.value = v; prefs.edit().apply { if (v == null) remove("accent") else putString("accent", v.storageId) }.apply() }
    fun setHome(v: HomeMode) { _home.value = v; prefs.edit().putInt("home", v.code).apply() }
    fun setShare(v: ShareMode) { _share.value = v; prefs.edit().putString("share", v.storageId).apply() }
    fun setClipboardDetect(v: Boolean) { _clipboard.value = v; prefs.edit().putBoolean("clipboard", v).apply() }

    /** Settings backup (D-022): a small JSON the user saves wherever they like. Only appearance/behaviour, no personal data. */
    fun exportJson(): String = org.json.JSONObject().apply {
        put("app", "HapipTube"); put("version", 1)
        put("design", _design.value.storageId); put("mode", _mode.value.storageId)
        _accent.value?.let { put("accent", it.storageId) }
        put("home", _home.value.code); put("share", _share.value.storageId); put("clipboard", _clipboard.value)
        put("icon", prefs.getString("icon", "h"))
    }.toString(2)

    /** @return false when the text is not a HapipTube backup (nothing is changed in that case). */
    fun importJson(text: String): Boolean {
        val o = try { org.json.JSONObject(text) } catch (e: Exception) { return false }
        if (o.optString("app") != "HapipTube") return false
        setDesign(DesignId.from(o.optString("design")))
        setMode(ThemeMode.from(o.optString("mode")))
        setAccent(Accent.from(o.optString("accent")))
        setHome(HomeMode.from(o.optInt("home", HomeMode.ALL_TRENDING.code)))
        setShare(ShareMode.from(o.optString("share")))
        setClipboardDetect(o.optBoolean("clipboard", false))
        prefs.edit().putString("icon", AppIcon.from(o.optString("icon")).storageId).apply()
        return true
    }
}
