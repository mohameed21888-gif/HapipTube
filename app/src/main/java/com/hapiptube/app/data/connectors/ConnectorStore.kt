package com.hapiptube.app.data.connectors

import android.content.Context
import com.hapiptube.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Knows which connectors are installed: the ones bundled in the APK (trusted by the APK's own signature) and the
 * ones downloaded later (accepted ONLY when their ECDSA signature verifies against the key shipped in the APK).
 * The newest compatible version of each connector wins. A connector that fails to load never affects the others.
 */
class ConnectorStore private constructor(private val context: Context) {

    data class Info(val id: String, val displayName: String, val version: Int, val origin: ConnectorOrigin)

    data class RefreshResult(val updated: List<String>, val needsAppUpdate: List<String>, val errors: List<String>)

    @Volatile private var loaded: List<Connector> = load()

    fun all(): List<Connector> = loaded

    fun infos(): List<Info> = loaded.map { Info(it.id, it.displayName, it.version, it.origin) }

    fun forUrl(url: String): Connector? = loaded.firstOrNull { it.handles(url) }

    private val dir get() = File(context.filesDir, "connectors").apply { mkdirs() }

    private fun load(): List<Connector> {
        val best = HashMap<String, Connector>()
        fun offer(c: Connector) {
            if (c.engine > ENGINE_VERSION) return // needs a newer app (shown in settings after a refresh)
            val cur = best[c.id]
            if (cur == null || c.version > cur.version) best[c.id] = c
        }
        // 1) bundled
        try {
            val index = JSONObject(context.assets.open("connectors/index.json").bufferedReader().use { it.readText() })
            val list = index.getJSONArray("connectors")
            for (i in 0 until list.length()) {
                try {
                    val file = list.getJSONObject(i).getString("file")
                    offer(Connector.parse(context.assets.open("connectors/$file").use { it.readBytes() }, ConnectorOrigin.BUNDLED))
                } catch (e: Exception) { /* one broken bundled connector must not hide the rest */ }
            }
        } catch (e: Exception) { /* no bundled index */ }
        // 2) downloaded updates: re-verified every load
        val key = ConnectorVerifier.loadPublicKey(context)
        if (key != null) {
            dir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
                try {
                    val bytes = f.readBytes()
                    val sig = File(f.path + ".sig").readText()
                    if (ConnectorVerifier.verify(key, bytes, sig)) offer(Connector.parse(bytes, ConnectorOrigin.UPDATED))
                } catch (e: Exception) { /* ignore this file */ }
            }
        }
        return best.values.sortedBy { it.displayName }
    }

    /**
     * Checks the repository for newer connectors (public GitHub raw files next to the APK source). Every downloaded
     * file is verified before it is stored; an unverifiable file is discarded and reported.
     */
    suspend fun refresh(): RefreshResult = withContext(Dispatchers.IO) {
        val updated = ArrayList<String>(); val needsApp = ArrayList<String>(); val errors = ArrayList<String>()
        val repo = BuildConfig.UPDATE_REPO
        val key = ConnectorVerifier.loadPublicKey(context)
        if (repo.isBlank()) return@withContext RefreshResult(updated, needsApp, listOf("لم يُضبط مستودع التحديثات في هذا البناء"))
        if (key == null) return@withContext RefreshResult(updated, needsApp, listOf("مفتاح توقيع الموصّلات غير مضبوط بعد، الموصّلات المدمجة فقط تعمل"))

        val base = "https://raw.githubusercontent.com/$repo/main/app/src/main/assets/connectors/"
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
        fun get(name: String): ByteArray {
            client.newCall(Request.Builder().url(base + name).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("كود ${r.code} لـ $name")
                return r.body?.bytes() ?: throw IOException("فارغ: $name")
            }
        }
        try {
            val index = JSONObject(String(get("index.json"), Charsets.UTF_8)).getJSONArray("connectors")
            for (i in 0 until index.length()) {
                val e = index.getJSONObject(i)
                val id = e.getString("id")
                try {
                    val version = e.getInt("version")
                    val current = loaded.firstOrNull { it.id == id }?.version ?: 0
                    if (version <= current) continue
                    if (e.optInt("engine", 1) > ENGINE_VERSION) { needsApp += id; continue }
                    val file = e.getString("file")
                    require(Regex("[a-z0-9_]{1,32}\\.json").matches(file)) { "bad file name" }
                    val bytes = get(file)
                    val sig = String(get("$file.sig"), Charsets.UTF_8)
                    if (!ConnectorVerifier.verify(key, bytes, sig)) { errors += "توقيع $id غير صحيح، تم تجاهله"; continue }
                    val parsed = Connector.parse(bytes, ConnectorOrigin.UPDATED)
                    if (parsed.id != id || parsed.version != version) { errors += "بيانات $id لا تطابق الفهرس"; continue }
                    File(dir, file).writeBytes(bytes)
                    File(dir, "$file.sig").writeText(sig)
                    updated += id
                } catch (ex: Exception) {
                    errors += "تعذّر تحديث $id"
                }
            }
        } catch (ex: Exception) {
            errors += "تعذّر الاتصال بمستودع الموصّلات"
        }
        if (errors.isEmpty()) prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
        if (updated.isNotEmpty()) loaded = load()
        RefreshResult(updated, needsApp, errors)
    }

    private val prefs get() = context.getSharedPreferences("connectors", Context.MODE_PRIVATE)

    fun lastCheckMillis(): Long = prefs.getLong("last_check", 0L)

    /** Automatic check at most once every 24 hours; returns null when it is not due yet. Never throws. */
    suspend fun refreshIfDue(): RefreshResult? {
        if (System.currentTimeMillis() - lastCheckMillis() < 24L * 60 * 60 * 1000) return null
        return try { refresh() } catch (e: Exception) { null }
    }

    companion object {
        @Volatile private var INSTANCE: ConnectorStore? = null
        fun getInstance(context: Context): ConnectorStore =
            INSTANCE ?: synchronized(this) { INSTANCE ?: ConnectorStore(context.applicationContext).also { INSTANCE = it } }
    }
}
