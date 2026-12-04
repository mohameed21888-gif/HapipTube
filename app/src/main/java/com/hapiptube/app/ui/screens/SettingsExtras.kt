package com.hapiptube.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hapiptube.app.data.download.DownloadSettings
import com.hapiptube.app.ui.design.AppIcon
import com.hapiptube.app.ui.design.IconSwitcher
import com.hapiptube.app.ui.design.UiSettings
import com.hapiptube.app.ui.theme.Hapip

// ---------------------------------------------------------------- download folders

internal fun LazyListScope.storageSection() {
    group("مجلد التنزيل")
    item { FolderPicker(isAudio = false, title = "مجلد الفيديو", defaultName = "Movies/HapipTube") }
    item { FolderPicker(isAudio = true, title = "مجلد الصوت", defaultName = "Music/HapipTube") }
    item { WifiOnlySwitch() }
}

@Composable
private fun WifiOnlySwitch() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(DownloadSettings.wifiOnly(context)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("التنزيل عبر الواي فاي فقط")
            Text("التنزيلات الجديدة أو المستأنفة تنتظر شبكة واي فاي ولا تستهلك باقة الجوال. لا يؤثر على ما يعمل الآن.", color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
        }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = { on = it; DownloadSettings.setWifiOnly(context, it) })
    }
}

private fun describeTree(uri: Uri): String {
    // content://.../tree/primary%3ADownload%2FHapip  ->  primary:Download/Hapip
    val last = Uri.decode(uri.lastPathSegment ?: return uri.toString())
    return last.substringAfter(':', last).ifBlank { last }
}

@Composable
private fun FolderPicker(isAudio: Boolean, title: String, defaultName: String) {
    val context = LocalContext.current
    var current by remember { mutableStateOf(DownloadSettings.treeUri(context, isAudio)) }
    var note by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                DownloadSettings.setTreeUri(context, isAudio, uri)
                current = uri; note = null
            } catch (e: Exception) {
                note = "تعذّر الحصول على إذن الكتابة في هذا المجلد، اختر مجلدًا آخر."
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(current?.let { describeTree(it) } ?: "الافتراضي: $defaultName", color = Hapip.extras.palette.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker.launch(null) }) { Text("اختيار مجلد") }
            if (current != null) OutlinedButton(onClick = { DownloadSettings.setTreeUri(context, isAudio, null); current = null }) { Text("الافتراضي") }
        }
        note?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

// ---------------------------------------------------------------- app icon

internal fun LazyListScope.iconSection() {
    group("أيقونة التطبيق")
    item { IconChoices() }
}

@Composable
private fun IconChoices() {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf(IconSwitcher.chosen(context)) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AppIcon.entries.forEach { icon ->
            Row(Modifier.fillMaxWidth()) {
                androidx.compose.material3.RadioButton(selected = chosen == icon, onClick = { IconSwitcher.choose(context, icon); chosen = icon })
                Text(icon.arabicName, Modifier.padding(top = 12.dp))
            }
        }
        Text("يتغيّر الشكل بعد الخروج من التطبيق. قد يعيد بعض أنواع الشاشة الرئيسية ترتيب الاختصار.", color = Hapip.extras.palette.muted)
    }
}

// ---------------------------------------------------------------- settings backup

internal fun LazyListScope.quickNotificationSection() {
    group("اختصار الإشعار")
    item { QuickNotificationSwitch() }
}

@Composable
private fun QuickNotificationSwitch() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(com.hapiptube.app.data.download.QuickNotification.isEnabled(context)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("إشعار دائم «الصق وحمّل»")
            Text("يظهر في الإشعارات لتنزيل الرابط المنسوخ بضغطة واحدة. يحتاج السماح بالإشعارات.", color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
        }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = { on = it; com.hapiptube.app.data.download.QuickNotification.setEnabled(context, it) })
    }
}

internal fun LazyListScope.backupSection() {
    group("نسخة احتياطية للإعدادات")
    item { BackupButtons() }
}

@Composable
private fun BackupButtons() {
    val context = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) status = try {
            context.contentResolver.openOutputStream(uri)?.use { it.write(UiSettings.exportJson().toByteArray(Charsets.UTF_8)) }
            "تم حفظ النسخة."
        } catch (e: Exception) { "تعذّر حفظ الملف." }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) status = try {
            val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(64 * 1024).toByteArray().toString(Charsets.UTF_8) }.orEmpty()
            if (UiSettings.importJson(text)) "تم استرجاع الإعدادات." else "هذا الملف ليس نسخة من HapipTube."
        } catch (e: Exception) { "تعذّر قراءة الملف." }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("يحفظ التصميم والسمة والألوان وأسلوب الرئيسية والأيقونة. لا يحفظ التنزيلات ولا المجلدات.", color = Hapip.extras.palette.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { export.launch("hapiptube-settings.json") }) { Text("حفظ نسخة") }
            OutlinedButton(onClick = { import.launch(arrayOf("application/json", "text/plain")) }) { Text("استرجاع نسخة") }
        }
        status?.let { Text(it) }
    }
}

// ---------------------------------------------------------------- about the developer

private const val DEV_PHONE = "01114917064"

internal fun LazyListScope.privacySection() {
    group("الخصوصية")
    item { BrowserDataCard() }
}

@Composable
private fun BrowserDataCard() {
    var cleared by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("المتصفح الداخلي يحتفظ بتسجيل دخولك في المواقع (كوكيز) لتبقى حساباتك مفتوحة. يمكنك مسحها في أي وقت.", color = Hapip.extras.palette.muted)
        OutlinedButton(onClick = {
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            android.webkit.CookieManager.getInstance().flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
            cleared = true
        }) { Text(if (cleared) "تم المسح" else "مسح بيانات المتصفح (الكوكيز والتخزين)") }
    }
}

internal fun LazyListScope.healthSection() {
    group("صحة التطبيق")
    item { HealthCard() }
}

@Composable
private fun HealthCard() {
    val context = LocalContext.current
    val repository = com.hapiptube.app.data.download.DownloadRepository.getInstance(context)
    val tasks by repository.observeAll().collectAsState(initial = emptyList())
    var items by remember { mutableStateOf<List<com.hapiptube.app.health.HealthItem>?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("يفحص الأشياء التي تفسّر غالبًا سبب فشل التنزيل. لا يغيّر أي إعداد، ولا يرسل شيئًا لأي جهة.", color = Hapip.extras.palette.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { items = com.hapiptube.app.health.HealthCheck.run(context, tasks) }) { Text("افحص الآن") }
            OutlinedButton(enabled = items != null, onClick = {
                val text = com.hapiptube.app.health.HealthCheck.report(context, items.orEmpty(), tasks)
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, "مشاركة التقرير").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("مشاركة تقرير") }
        }
        items?.forEach { h ->
            val mark = when (h.level) { com.hapiptube.app.health.Level.OK -> "✔"; com.hapiptube.app.health.Level.NOTE -> "ℹ"; com.hapiptube.app.health.Level.WARN -> "⚠" }
            Text("$mark ${h.title}: ${h.detail}")
        }
        if (com.hapiptube.app.health.CrashLog.last(context) != null) {
            OutlinedButton(onClick = { com.hapiptube.app.health.CrashLog.clear(context); items = null }) { Text("مسح سجل الانهيار") }
        }
    }
}

internal fun LazyListScope.aboutSection() {
    group("عن المطوّر")
    item { DeveloperCard() }
}

@Composable
private fun DeveloperCard() {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    fun open(link: String) {
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { /* no app to open it */ }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("محمد حسن هابيب", style = MaterialTheme.typography.titleMedium)
        Text("Mohammed Hassan Hapip · مطوّر مصري", color = Hapip.extras.palette.muted)
        Text("تطبيق HapipTube للاستخدام الشخصي والعائلي. للدعم أو الاقتراحات:")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { open("https://wa.me/2$DEV_PHONE") }) { Text("واتساب") }
            Button(onClick = { open("https://t.me/+2$DEV_PHONE") }) { Text("تيليجرام") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { open("https://www.facebook.com/12345mohameed") }) { Text("فيسبوك") }
            Button(onClick = { open("https://discord.gg/W9huVXkfg") }) { Text("ديسكورد") }
        }
        OutlinedButton(onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("cash", DEV_PHONE)); copied = true
        }) { Text(if (copied) "تم نسخ الرقم" else "نسخ رقم محفظة كاش: $DEV_PHONE") }
        Text("الدعم المالي اختياري تمامًا، ولا شيء في التطبيق مرتبط به.", color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
    }
}


// ---------------------------------------------------------------- app lock

internal fun LazyListScope.lockSection() {
    group("قفل التطبيق")
    item { AppLockSwitch() }
}

@Composable
private fun AppLockSwitch() {
    val context = LocalContext.current
    val secure = remember { com.hapiptube.app.data.AppLock.isDeviceSecure(context) }
    var on by remember { mutableStateOf(com.hapiptube.app.data.AppLock.enabled(context)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("طلب قفل الهاتف عند فتح التطبيق")
            Text(
                if (secure) "يستخدم بصمة أو رمز أو نمط قفل الهاتف نفسه، ويُطلب بعد ترك التطبيق أكثر من 30 ثانية."
                else "اضبط قفل شاشة للهاتف أولًا (رمز أو نمط أو بصمة) ثم عُد لتفعيل هذا الخيار.",
                color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall
            )
        }
        androidx.compose.material3.Switch(
            checked = on, enabled = secure,
            onCheckedChange = { on = it; com.hapiptube.app.data.AppLock.setEnabled(context, it) }
        )
    }
}


// ---------------------------------------------------------------- about + open-source licenses (F-008 / T-006)

internal fun LazyListScope.licensesSection() {
    group("النسخة والتراخيص")
    item { AboutCard() }
}

private val LICENSES = listOf(
    "NewPipeExtractor" to "استخراج الروابط · GPLv3",
    "TAndroidLame / LAME" to "ترميز MP3 · الغلاف GPLv3 وLAME بـ LGPL",
    "OkHttp / Okio" to "الشبكة · Apache-2.0",
    "AndroidX (Compose / Room / WorkManager / Media3)" to "الواجهة والتخزين والمشغّل · Apache-2.0",
    "Mozilla Rhino" to "تنفيذ JS داخل المستخرج · MPL-2.0",
    "jsoup" to "تحليل HTML · MIT",
    "IBM Plex Sans Arabic / Readex Pro / Noto Sans Arabic" to "الخطوط · SIL OFL 1.1"
)

@Composable
private fun AboutCard() {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("HapipTube ${com.hapiptube.app.BuildConfig.VERSION_NAME}")
        Text("التطبيق مرخّص GPLv3 (نص الرخصة في ملف LICENSE بالمستودع).", color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { open = !open }) { Text(if (open) "إخفاء التراخيص" else "التراخيص مفتوحة المصدر") }
        if (open) {
            LICENSES.forEach { (name, desc) ->
                Text(name)
                Text(desc, color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
