package com.hapiptube.app.health

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.hapiptube.app.BuildConfig
import com.hapiptube.app.data.connectors.ConnectorStore
import com.hapiptube.app.data.connectors.ConnectorVerifier
import com.hapiptube.app.data.download.DownloadSettings
import com.hapiptube.app.data.local.DownloadTaskEntity
import java.text.DateFormat
import java.util.Date

enum class Level { OK, NOTE, WARN }

data class HealthItem(val title: String, val level: Level, val detail: String)

/**
 * "App health" (D-016 item 15): checks the things that most often explain "why didn't my download work", in plain words.
 * Read-only: it never changes a setting. Every check is isolated, so one failing check shows as a note, not a crash.
 */
object HealthCheck {

    private inline fun safe(title: String, block: () -> HealthItem): HealthItem =
        try { block() } catch (e: Exception) { HealthItem(title, Level.NOTE, "تعذّر الفحص") }

    private fun mb(bytes: Long) = bytes / (1024 * 1024)

    fun run(context: Context, tasks: List<DownloadTaskEntity>): List<HealthItem> {
        val items = ArrayList<HealthItem>()

        items += safe("قدرات الجهاز") {
            HealthItem("قدرات الجهاز", Level.OK, com.hapiptube.app.data.download.DeviceProfile.summary())
        }

        items += safe("المساحة الفارغة") {
            val free = StatFs(Environment.getDataDirectory().path).availableBytes
            when {
                free < 300L * 1024 * 1024 -> HealthItem("المساحة الفارغة", Level.WARN, "${mb(free)} ميجا فقط. التنزيلات الكبيرة ستفشل، احذف شيئًا.")
                free < 1024L * 1024 * 1024 -> HealthItem("المساحة الفارغة", Level.NOTE, "${mb(free)} ميجا. تكفي للمقاطع القصيرة.")
                else -> HealthItem("المساحة الفارغة", Level.OK, "${mb(free)} ميجا متاحة.")
            }
        }

        items += safe("الإنترنت") {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetworkInfo
            when {
                net == null || !net.isConnected -> HealthItem("الإنترنت", Level.WARN, "لا يوجد اتصال الآن.")
                cm.isActiveNetworkMetered -> HealthItem("الإنترنت", Level.NOTE, "متصل ببيانات الجوال (قد تُحتسب من باقتك).")
                else -> HealthItem("الإنترنت", Level.OK, "متصل بشبكة غير محدودة.")
            }
        }

        items += safe("الإشعارات") {
            val granted = if (Build.VERSION.SDK_INT >= 33)
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            else NotificationManagerCompat.from(context).areNotificationsEnabled()
            if (granted) HealthItem("الإشعارات", Level.OK, "مسموحة، ستظهر لك حالة التنزيل.")
            else HealthItem("الإشعارات", Level.WARN, "غير مسموحة. التنزيل يعمل لكن لن ترى تقدمه. فعّلها من إعدادات الهاتف.")
        }

        items += safe("توفير البطارية") {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isIgnoringBatteryOptimizations(context.packageName)) HealthItem("توفير البطارية", Level.OK, "التطبيق مستثنى، التنزيل في الخلفية أكثر ثباتًا.")
            else HealthItem("توفير البطارية", Level.NOTE, "بعض الهواتف توقف التنزيل الطويل في الخلفية. إن حدث ذلك استثنِ التطبيق من إعدادات البطارية.")
        }

        for ((isAudio, name) in listOf(false to "مجلد الفيديو", true to "مجلد الصوت")) {
            items += safe(name) {
                val tree = DownloadSettings.treeUri(context, isAudio)
                if (tree == null) HealthItem(name, Level.OK, "الافتراضي (${if (isAudio) "Music" else "Movies"}/HapipTube).")
                else {
                    val ok = context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }
                    if (ok) HealthItem(name, Level.OK, "مجلد مخصص، الإذن سليم.")
                    else HealthItem(name, Level.WARN, "الإذن بالكتابة في المجلد المخصص انتهى. اختر المجلد من جديد أو ارجع للافتراضي، وإلا سيُحفظ في المكان الافتراضي.")
                }
            }
        }

        if (Build.VERSION.SDK_INT <= 28) items += safe("إذن التخزين") {
            val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            if (ok) HealthItem("إذن التخزين", Level.OK, "ممنوح.") else HealthItem("إذن التخزين", Level.WARN, "غير ممنوح. أندرويد 9 وأقدم يحتاجه لحفظ الملفات في المعرض.")
        }

        items += safe("تحديثات الموصّلات") {
            val key = ConnectorVerifier.loadPublicKey(context)
            val last = ConnectorStore.getInstance(context).lastCheckMillis()
            when {
                BuildConfig.UPDATE_REPO.isBlank() -> HealthItem("تحديثات الموصّلات", Level.NOTE, "لم يُضبط مستودع التحديثات في هذا البناء.")
                key == null -> HealthItem("تحديثات الموصّلات", Level.NOTE, "مفتاح التوقيع غير مضبوط بعد، تعمل الموصّلات المدمجة فقط.")
                last == 0L -> HealthItem("تحديثات الموصّلات", Level.NOTE, "لم يُفحص بعد.")
                else -> HealthItem("تحديثات الموصّلات", Level.OK, "آخر فحص: " + DateFormat.getDateTimeInstance().format(Date(last)))
            }
        }

        val failed = tasks.filter { it.status == "Failed" }
        items += if (failed.isEmpty()) HealthItem("التنزيلات الفاشلة", Level.OK, "لا يوجد.")
        else HealthItem("التنزيلات الفاشلة", Level.NOTE, "${failed.size} تنزيل فشل. أكثر الأسباب: " + failed.mapNotNull { it.errorCode }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3).joinToString("، ") { "${it.key} (${it.value})" }.ifBlank { "غير محدد" })

        items += HealthItem("آخر انهيار", if (CrashLog.last(context) == null) Level.OK else Level.WARN,
            if (CrashLog.last(context) == null) "لم يحدث انهيار مسجَّل." else "سُجّل انهيار سابق. أرسل التقرير للمطوّر ليصلحه.")
        return items
    }

    /** Plain-text report the user can share. Contains no links, titles or file names: only hosts of failed items. */
    fun report(context: Context, items: List<HealthItem>, tasks: List<DownloadTaskEntity>): String = buildString {
        appendLine("HapipTube ${BuildConfig.VERSION_NAME}")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine()
        items.forEach { appendLine("[${it.level}] ${it.title}: ${it.detail}") }
        val failed = tasks.filter { it.status == "Failed" }.takeLast(10)
        if (failed.isNotEmpty()) {
            appendLine()
            appendLine("آخر التنزيلات الفاشلة:")
            failed.forEach { appendLine("- ${hostOf(it.sourceUrl)} | ${it.mediaType} | ${it.quality ?: it.requestedQuality ?: "-"} | ${it.errorCode ?: "-"}") }
        }
        CrashLog.last(context)?.let { appendLine(); appendLine("آخر انهيار:"); appendLine(redactLinks(it)) }
    }

    /** Exception messages sometimes embed full URLs (with tokens); they must not leave the phone in a shared report. */
    private fun redactLinks(text: String): String = text.replace(Regex("(?i)[a-z][a-z0-9+.-]*://\\S+"), "[رابط محذوف]")

    private fun hostOf(url: String): String = try { java.net.URI(url).host ?: "?" } catch (e: Exception) { "?" }
}
