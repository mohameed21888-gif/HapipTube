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

    /** A HapipTube APK is a few tens of MB; anything far beyond that is not a legitimate update. */
    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    sealed interface DownloadResult {
        data class Ready(val file: File) : DownloadResult
        data class Failed(val message: String) : DownloadResult
    }

    /** [onProgress] gets 0f..1f, or -1f when the size is unknown. */
    suspend fun download(context: Context, offer: UpdateOffer, onProgress: (Float) -> Unit): DownloadResult =
        withContext(Dispatchers.IO) {
            // Private internal storage (not the shared external folder): on Android 9 and older another app could
            // otherwise swap the file between our verification and the installer reading it.
            val dir = File(context.filesDir, "updates")
            dir.mkdirs()
            // Old update files are useless once a newer one is requested; keeps this folder from growing.
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, offer.apkName)
            val partial = File(dir, offer.apkName + ".part")
            try {
                client.newCall(Request.Builder().url(offer.apkUrl).build()).execute().use { response ->
                    if (!response.isSuccessful) return@withContext DownloadResult.Failed("فشل التنزيل: ${response.code}")
                    val body = response.body ?: return@withContext DownloadResult.Failed("رد فارغ")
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
                                if (done > MAX_APK_BYTES) {
                                    partial.delete()
                                    return@withContext DownloadResult.Failed("حجم ملف التحديث أكبر من المسموح")
                                }
                                onProgress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                            }
                        }
                    }
                    if (total > 0 && done != total) {
                        partial.delete()
                        return@withContext DownloadResult.Failed("انقطع التنزيل قبل أن يكتمل")
                    }
                    val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (offer.sha256 != null && offer.sha256 != actualHash) {
                        partial.delete()
                        return@withContext DownloadResult.Failed("الملف المنزَّل لا يطابق المنشور (بصمة SHA-256 مختلفة)، أُلغي التحديث")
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
                DownloadResult.Failed("مشكلة في الاتصال أثناء التنزيل")
            }
        }

    /** The system installer is the real signature gatekeeper; this just avoids launching an install that cannot work. */
    private fun validateApk(context: Context, file: File, expectedVersionCode: Int): String? {
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            ?: return "الملف المنزَّل ليس حزمة APK سليمة"
        if (info.packageName != context.packageName) return "هذا الملف يتبع تطبيقًا آخر"
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        if (code != expectedVersionCode.toLong()) return "رقم الإصدار داخل الملف لا يطابق المنشور"
        if (!sameSigner(context, file)) return "هذا الملف موقَّع بمفتاح مختلف عن التطبيق الحالي، لن يُثبَّت"
        return null
    }

    /** Same signing certificate as the installed app (Android would refuse the update anyway; this fails early and clearly). */
    @Suppress("DEPRECATION")
    private fun sameSigner(context: Context, file: File): Boolean {
        return try {
            val pm = context.packageManager
            fun hashes(sigs: Array<android.content.pm.Signature>?): Set<String> =
                sigs.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.toSet()
            val (mine, theirs) = if (Build.VERSION.SDK_INT >= 28) {
                val flag = PackageManager.GET_SIGNING_CERTIFICATES
                val own = pm.getPackageInfo(context.packageName, flag).signingInfo
                val apk = pm.getPackageArchiveInfo(file.absolutePath, flag)?.signingInfo
                hashes(own?.apkContentsSigners) to hashes(apk?.apkContentsSigners)
            } else {
                val flag = PackageManager.GET_SIGNATURES
                hashes(pm.getPackageInfo(context.packageName, flag).signatures) to
                    hashes(pm.getPackageArchiveInfo(file.absolutePath, flag)?.signatures)
            }
            mine.isNotEmpty() && mine == theirs
        } catch (e: Exception) {
            false
        }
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
