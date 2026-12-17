package com.hapiptube.app.ui.screens

import com.hapiptube.app.ui.design.HapipButton
import com.hapiptube.app.ui.design.HapipOutlinedButton

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.hapiptube.app.R
import kotlinx.coroutines.launch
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
            HapipOutlinedButton(onClick = { picker.launch(null) }) { Text("اختيار مجلد") }
            if (current != null) HapipOutlinedButton(onClick = { DownloadSettings.setTreeUri(context, isAudio, null); current = null }) { Text("الافتراضي") }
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
            HapipOutlinedButton(onClick = { export.launch("hapiptube-settings.json") }) { Text("حفظ نسخة") }
            HapipOutlinedButton(onClick = { import.launch(arrayOf("application/json", "text/plain")) }) { Text("استرجاع نسخة") }
        }
        status?.let { Text(it) }
    }
}

// ---------------------------------------------------------------- about the developer

private const val DEV_PHONE = "01114917064"
private const val DEV_NAME = "Mohammed Hassan Hapip"

internal fun LazyListScope.privacySection() {
    group("الخصوصية")
    item { BrowserDataCard() }
    item { WipeAllDataCard() }
}

@Composable
private fun BrowserDataCard() {
    val context = LocalContext.current
    var cleared by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("يمسح كل جلسات تسجيل الدخول المحفوظة للمواقع (كوكيز) وتخزين صفحات الدخول. بعدها تحتاج لتسجيل الدخول من جديد لو أردت.", color = Hapip.extras.palette.muted)
        HapipOutlinedButton(onClick = {
            com.hapiptube.app.data.engine.EngineCookies.signOutAll(context)
            android.webkit.WebStorage.getInstance().deleteAllData()
            cleared = true
        }) { Text(if (cleared) "تم المسح" else "مسح بيانات المتصفح (الكوكيز والتخزين)") }
    }
}

@Composable
private fun WipeAllDataCard() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("يمسح سجل التنزيلات وإعدادات المشغّل (المعادل وتخطي الصمت وأماكن التوقف) والترجمات وأماكن التوقف وجلسات الدخول وبيانات المتصفح. الفيديوهات والصوتيات التي نزّلتها تبقى على هاتفك ولا تُمسح. الأفضل ألا يكون هناك تنزيل شغّال.", color = Hapip.extras.palette.muted)
        HapipOutlinedButton(onClick = { confirm = true }) { Text(if (done) "تم المسح" else "مسح كل بياناتي") }
    }
    if (confirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("مسح كل بياناتي؟") },
            text = { Text("لا يمكن التراجع. ملفات الوسائط على الهاتف لن تُمسح.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirm = false
                    scope.launch {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            try { com.hapiptube.app.data.local.AppDatabase.getInstance(context).clearAllTables() } catch (ignored: Exception) { }
                            try { java.io.File(context.filesDir, "subtitles").deleteRecursively() } catch (ignored: Exception) { }
                            for (name in listOf("player_prefs", "device_profile")) {
                                try { context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE).edit().clear().commit() } catch (ignored: Exception) { }
                            }
                        }
                        com.hapiptube.app.data.engine.EngineCookies.signOutAll(context)
                        android.webkit.WebStorage.getInstance().deleteAllData()
                        android.webkit.CookieManager.getInstance().removeAllCookies(null)
                        done = true
                    }
                }) { Text("مسح") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirm = false }) { Text("إلغاء") } }
        )
    }
}

internal fun LazyListScope.engineSection() {
    group("محرك التنزيل العالمي")
    item { EngineCard() }
}

@Composable
private fun EngineCard() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var version by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(com.hapiptube.app.data.engine.EnginePackStore.autoEnabled(context)) }
    var canRollback by remember { mutableStateOf(com.hapiptube.app.data.engine.EnginePackStore.hasRollback(context)) }
    fun refreshVersion() {
        scope.launch {
            version = com.hapiptube.app.data.engine.EnginePackStore.installedVersion(context)
                ?: com.hapiptube.app.data.engine.YtDlpEngine.version(context)
            canRollback = com.hapiptube.app.data.engine.EnginePackStore.hasRollback(context)
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { refreshVersion() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "هو الذي يقرأ روابط فيسبوك وX وتيك توك وإنستجرام وبقية المواقع. المواقع تغيّر نفسها كثيرًا، لذلك يُحدَّث المحرك وحده " +
                "بدون تحديث التطبيق. كل تحديث يُتحقق من توقيعه قبل التثبيت، وإن لم يعمل تُعاد النسخة السابقة تلقائيًا.",
            color = Hapip.extras.palette.muted
        )
        Text("إصدار المحرك: " + (version ?: "غير معروف بعد"))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Switch(checked = auto, onCheckedChange = {
                auto = it; com.hapiptube.app.data.engine.EnginePackStore.setAuto(context, it)
            })
            Text("تحديث المحرك تلقائيًا (مرة في اليوم)")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HapipOutlinedButton(enabled = !busy, onClick = {
                busy = true; status = "جارٍ البحث عن تحديث…"
                scope.launch {
                    status = com.hapiptube.app.data.engine.EnginePackStore.update(context).message
                    refreshVersion()
                    busy = false
                }
            }) { Text("تحديث المحرك الآن") }
            if (canRollback) {
                HapipOutlinedButton(enabled = !busy, onClick = {
                    busy = true; status = "جارٍ الرجوع للنسخة السابقة…"
                    scope.launch {
                        status = com.hapiptube.app.data.engine.EnginePackStore.rollback(context).message
                        refreshVersion()
                        busy = false
                    }
                }) { Text("الرجوع للنسخة السابقة") }
            }
        }
        status?.let { Text(it) }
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
            HapipButton(onClick = { items = com.hapiptube.app.health.HealthCheck.run(context, tasks) }) { Text("افحص الآن") }
            HapipOutlinedButton(enabled = items != null, onClick = {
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
            HapipOutlinedButton(onClick = { com.hapiptube.app.health.CrashLog.clear(context); items = null }) { Text("مسح سجل الانهيار") }
        }
    }
}

internal fun LazyListScope.aboutSection() {
    group("لمحة عن المطور")
    item { DeveloperCard() }
}

@Composable
private fun DeveloperCard() {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    fun open(link: String) {
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { /* no app to open it */ }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(
            painter = painterResource(R.drawable.developer_photo),
            contentDescription = "Mohammed Hassan Hapip",
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(112.dp).shadow(6.dp, CircleShape).clip(CircleShape)
        )
        // The name stays in English whatever the app language (it is a proper name, never translated).
        Text(DEV_NAME, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        // WhatsApp: icon + the number itself on the button.
        HapipButton(
            onClick = { open("https://wa.me/2$DEV_PHONE") },
            containerColor = Color(0xFF25D366),
            contentColor = Color.White
        ) {
            Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(DEV_PHONE, fontWeight = FontWeight.SemiBold)
        }
        // Telegram / Facebook / Discord: icon-only round buttons that open the link.
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SocialDot("Telegram", Color(0xFF229ED9), { open("https://t.me/MOHAMEED_HASSAN_H") }) {
                Icon(Icons.AutoMirrored.Filled.Send, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            SocialDot("Facebook", Color(0xFF1877F2), { open("https://www.facebook.com/12345mohameed") }) {
                Text("f", color = Color.White, fontWeight = FontWeight.Black, fontSize = 26.sp)
            }
            SocialDot("Discord", Color(0xFF5865F2), { open("https://discord.gg/W9huVXkfg") }) {
                Icon(Icons.Filled.SportsEsports, null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
        HapipOutlinedButton(onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("cash", DEV_PHONE)); copied = true
        }) { Text(if (copied) "تم نسخ الرقم" else "نسخ رقم محفظة كاش: $DEV_PHONE") }
    }
}

@Composable
private fun SocialDot(label: String, color: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(48.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(color)
            .clickable(onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) { content() }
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
        HapipOutlinedButton(onClick = { open = !open }) { Text(if (open) "إخفاء التراخيص" else "التراخيص مفتوحة المصدر") }
        if (open) {
            LICENSES.forEach { (name, desc) ->
                Text(name)
                Text(desc, color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}


// ---------------------------------------------------------------- battery (Batch 4)

internal fun LazyListScope.batterySection() {
    group("التنزيل الطويل والبطارية")
    item { BatteryCard() }
}

@Composable
private fun BatteryCard() {
    val context = LocalContext.current
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
    var exempt by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(context.packageName)) }
    // Coming back from the system screen refreshes the state.
    val owner = context as? androidx.activity.ComponentActivity   // an Activity is a LifecycleOwner; no extra dependency needed
    androidx.compose.runtime.DisposableEffect(owner) {
        if (owner == null) return@DisposableEffect onDispose { }
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) exempt = pm.isIgnoringBatteryOptimizations(context.packageName)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (exempt) "التطبيق مستثنى من توفير البطارية: التنزيلات الطويلة لن تُقطع."
            else "بعض الهواتف توقف التنزيل الطويل عند إطفاء الشاشة. استثناء التطبيق من توفير البطارية يمنع ذلك (اختياري).",
            color = Hapip.extras.palette.muted
        )
        if (!exempt) {
            HapipOutlinedButton(onClick = {
                try {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { /* no such screen on this phone */ }
            }) { Text("فتح إعدادات البطارية") }
        }
    }
}
