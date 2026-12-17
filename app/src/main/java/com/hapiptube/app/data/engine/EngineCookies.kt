package com.hapiptube.app.data.engine

import android.content.Context
import android.webkit.CookieManager
import java.io.File

/**
 * Optional website sign-in for the universal engine (Batch 2b). The user signs in once inside a WebView; the cookies of
 * that site are copied into ONE private cookies file that yt-dlp reads (`--cookies`). yt-dlp only sends a site's cookies to
 * that site. The file lives in the app's private no-backup folder (not in the public library, not in Android backups),
 * and "Sign out" removes that site's lines. Nothing is ever uploaded anywhere by the app.
 */
object EngineCookies {

    data class Platform(val id: String, val name: String, val loginUrl: String, val domains: List<String>)

    val platforms: List<Platform> = listOf(
        Platform("facebook", "فيسبوك", "https://m.facebook.com/login/", listOf("facebook.com")),
        Platform("instagram", "إنستجرام", "https://www.instagram.com/accounts/login/", listOf("instagram.com")),
        Platform("x", "X (تويتر)", "https://x.com/i/flow/login", listOf("x.com", "twitter.com")),
        Platform("tiktok", "تيك توك", "https://www.tiktok.com/login", listOf("tiktok.com")),
        Platform("reddit", "ريديت", "https://www.reddit.com/login/", listOf("reddit.com")),
        Platform("vimeo", "فيميو", "https://vimeo.com/log_in", listOf("vimeo.com"))
    )

    private const val HEADER = "# Netscape HTTP Cookie File"

    private fun file(context: Context) = File(File(context.noBackupFilesDir, "engine").apply { mkdirs() }, "cookies.txt")

    /** The cookies file to hand to yt-dlp, or null when the user never signed in anywhere. */
    fun fileIfAny(context: Context): File? = file(context).takeIf { it.isFile && it.length() > HEADER.length + 2 }

    fun isSignedIn(context: Context, platform: Platform): Boolean {
        val f = fileIfAny(context) ?: return false
        return platform.domains.any { d -> f.useLines { lines -> lines.any { it.startsWith(".$d\t") } } }
    }

    /** Copies the WebView's current cookies for [platform] into the cookies file (replacing that site's older lines). Returns how many were saved. */
    fun saveFromWebView(context: Context, platform: Platform): Int {
        val cm = CookieManager.getInstance()
        cm.flush()
        val kept = readLines(context).filterNot { line -> platform.domains.any { d -> line.startsWith(".$d\t") } }.toMutableList()
        var saved = 0
        for (d in platform.domains) {
            val raw = cm.getCookie("https://www.$d") ?: continue
            raw.split(";").map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
                val name = pair.substringBefore('=').trim()
                val value = pair.substringAfter('=').trim()
                if (name.isNotEmpty() && name.none { it.isISOControl() } && value.none { it.isISOControl() }) {
                    // domain, include-subdomains, path, secure, expiry (far future: the session ends when the site says so), name, value
                    kept += ".$d\tTRUE\t/\tTRUE\t2147483647\t$name\t$value"
                    saved++
                }
            }
        }
        write(context, kept)
        return saved
    }

    fun signOut(context: Context, platform: Platform) {
        write(context, readLines(context).filterNot { line -> platform.domains.any { d -> line.startsWith(".$d\t") } })
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    fun signOutAll(context: Context) {
        file(context).delete()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    private fun readLines(context: Context): List<String> =
        file(context).takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() && !it.startsWith("#") }.orEmpty()

    private fun write(context: Context, lines: List<String>) {
        file(context).writeText((listOf(HEADER) + lines).joinToString("\n") + "\n")
    }
}
