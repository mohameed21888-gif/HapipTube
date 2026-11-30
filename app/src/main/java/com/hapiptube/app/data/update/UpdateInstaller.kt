package com.hapiptube.app.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Downloads the update APK into the app's own folder, verifies it, then hands it to the system installer. */
object UpdateInstaller {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    sealed interface DownloadResult {
        data class Ready(val file: File) : DownloadResult
        data class Failed(val message: String) : DownloadResult
    }

    /** [onProgress] gets 0f..1f, or -1f when the size is unknown. */
    suspend fun download(context: Context, offer: UpdateOffer, onProgress: (Float) -> Unit): DownloadResult =
        withContext(Dispatchers.IO) {
            val dir = context.getExternalFilesDir("updates")
                ?: return@withContext DownloadResult.Failed("مفيش مساحة تخزين متاحة")
            dir.mkdirs()
            // Old update files are useless once a newer one is requested; keeps this folder from growing.
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, offer.apkName)
            val partial = File(dir, offer.apkName + ".part")
            try {
                client.newCall(Request.Builder().url(offer.apkUrl).build()).execute().use { response ->
                    if (!response.isSuccessful) return@withContext DownloadResult.Failed("فشل التنزيل: ${response.code}")
                    val body = response.body ?: return@withContext DownloadResult.Failed("رد فاضي")
                    val total = body.contentLength().takeIf { it > 0 } ?: offer.sizeBytes.takeIf { it > 0 } ?: -1L
                    val digest = MessageDigest.getInstance("SHA-256")
                    var done = 0L
                    body.byteStream().use { input ->
                        partial.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                digest.update(buffer, 0, n)
                                done += n
                                onProgress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                            }
                        }
                    }
                    if (total > 0 && done != total) {
                        partial.delete()
                        return@withContext DownloadResult.Failed("التنزيل اتقطع قبل ما يكتمل")
                    }
                    val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (offer.sha256 != null && offer.sha256 != actualHash) {
                        partial.delete()
                        return@withContext DownloadResult.Failed("الملف النازل مش مطابق للمنشور (بصمة SHA-256 مختلفة) — اتلغى")
                    }
                }
                if (!partial.renameTo(target)) return@withContext DownloadResult.Failed("تعذّر حفظ الملف")
                val problem = validateApk(context, target, offer.versionCode)
                if (problem != null) {
                    target.delete()
                    return@withContext DownloadResult.Failed(problem)
                }
                DownloadResult.Ready(target)
            } catch (e: CancellationException) {
                partial.delete()
                throw e
            } catch (e: IOException) {
                partial.delete()
                DownloadResult.Failed("مشكلة اتصال أثناء التنزيل")
            }
        }

    /** The system installer is the real signature gatekeeper; this just avoids launching an install that cannot work. */
    private fun validateApk(context: Context, file: File, expectedVersionCode: Int): String? {
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            ?: return "الملف النازل مش APK سليم"
        if (info.packageName != context.packageName) return "الملف ده تابع لتطبيق تاني"
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        if (code != expectedVersionCode.toLong()) return "رقم الإصدار داخل الملف مش مطابق للمنشور"
        return null
    }

    /** True if the user still has to allow "install unknown apps" for HapipTube (Android 8+, a one-time system setting). */
    fun needsInstallPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()

    fun permissionSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installIntent(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
