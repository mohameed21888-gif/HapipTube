package com.hapiptube.app.ui.screens

import com.hapiptube.app.ui.design.HapipButton

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hapiptube.app.data.download.DownloadRepository
import com.hapiptube.app.data.download.DownloadSettings
import com.hapiptube.app.data.library.LibraryFiles
import com.hapiptube.app.data.local.DownloadTaskEntity
import com.hapiptube.app.data.sources.LinkExtractor
import com.hapiptube.app.player.PlayerConnection
import com.hapiptube.app.ui.components.EditSheet
import com.hapiptube.app.ui.components.QualitySheet
import com.hapiptube.app.ui.components.TaskThumbnail
import com.hapiptube.app.ui.components.enqueueMessage
import com.hapiptube.app.ui.components.formatBytes
import com.hapiptube.app.ui.components.formatEta
import com.hapiptube.app.ui.components.formatSpeed
import com.hapiptube.app.ui.components.rememberSpeedBps
import com.hapiptube.app.ui.design.NavStyle
import com.hapiptube.app.ui.design.UiSettings
import com.hapiptube.app.ui.theme.Hapip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class MenuEntry(val label: String, val danger: Boolean, val action: () -> Unit)

private val ACTIVE = setOf("Queued", "Resolving", "Downloading", "Retrying", "Verifying")

/**
 * Downloads tab: every task with its picture, live speed / percent / size / time left, pause-resume-stop, and a
 * long-press menu (open, share, re-download, change quality or format, delete). Tapping a row after the first
 * long-press selects several rows for a bulk action. The button at the bottom downloads the last copied link.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen(onPlayStarted: () -> Unit) {
    val context = LocalContext.current
    val repository = DownloadRepository.getInstance(context)
    val connection = PlayerConnection.getInstance(context)
    val tasks by repository.observeAll().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val design by UiSettings.design.collectAsState()

    var selected by remember { mutableStateOf(setOf<Long>()) }
    var menuFor by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    var deleteFor by remember { mutableStateOf<List<DownloadTaskEntity>?>(null) }
    var qualityUrl by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val selecting = selected.isNotEmpty()
    val chosen = tasks.filter { it.id in selected }

    fun toggle(id: Long) { selected = if (id in selected) selected - id else selected + id }

    fun redownload(list: List<DownloadTaskEntity>, mediaType: String) {
        scope.launch {
            try {
                var last: DownloadRepository.EnqueueResult? = null
                list.map { it.sourceUrl }.distinct().forEach { last = repository.enqueueFromUrl(it, mediaType, null, allowDuplicate = true) }
                message = if (list.size == 1 && last != null) enqueueMessage(last!!) else "أُضيف ${list.size} إلى قائمة التنزيل"
            } catch (e: Exception) {
                message = "تعذّرت إعادة التنزيل"
            }
        }
    }

    fun removeFromList(list: List<DownloadTaskEntity>) {
        scope.launch {
            list.filter { it.status in ACTIVE || it.status == "Paused" }.forEach { repository.cancel(it.id) }
            list.forEach { repository.removeFromLibrary(it.id) }
            message = "أُزيل من القائمة"
        }
    }

    fun deleteEverywhere(list: List<DownloadTaskEntity>) {
        scope.launch {
            val failed = withContext(Dispatchers.IO) {
                list.count { t -> t.status == "Completed" && t.destinationUri != null && !LibraryFiles.delete(context, t.destinationUri) }
            }
            list.filter { it.status in ACTIVE || it.status == "Paused" }.forEach { repository.cancel(it.id) }
            list.forEach { repository.removeFromLibrary(it.id) }
            message = if (failed == 0) "تم الحذف نهائيًا" else "حُذف ما أمكن، و$failed ملف تعذّر حذفه (قد يكون مملوكًا لتطبيق آخر)"
        }
    }

    fun pasteLastLink() {
        val text = try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        } catch (e: Exception) { null }
        val link = LinkExtractor.firstUrl(text)
        if (link == null) message = "لا يوجد رابط منسوخ" else qualityUrl = link
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (selecting) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${selected.size} محدد", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { selected = tasks.map { it.id }.toSet() }) { Text("تحديد الكل") }
                    TextButton(onClick = { selected = emptySet() }) { Text("إلغاء") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { redownload(chosen, "video"); selected = emptySet() }) { Text("إعادة تنزيل فيديو") }
                    TextButton(onClick = { redownload(chosen, "audio"); selected = emptySet() }) { Text("إعادة تنزيل صوت") }
                    TextButton(onClick = { removeFromList(chosen); selected = emptySet() }) { Text("إزالة من القائمة") }
                    TextButton(onClick = { deleteFor = chosen }) { Text("حذف من الهاتف", color = MaterialTheme.colorScheme.error) }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("التنزيلات", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { scope.launch { repository.clearFinished() } }) { Text("مسح الفاشل والملغي") }
                }
            }
            message?.let { Text(it, color = Hapip.extras.accent, modifier = Modifier.clickable { message = null }) }
            if (tasks.isEmpty()) {
                Text("لا توجد تنزيلات. الصق رابطًا من الرئيسية لتبدأ.", color = Hapip.extras.palette.muted)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 190.dp)) {
                items(tasks, key = { it.id }) { task ->
                    TaskCard(
                        task = task,
                        isSelected = task.id in selected,
                        selecting = selecting,
                        onClick = {
                            when {
                                selecting -> toggle(task.id)
                                task.status == "Completed" && task.destinationUri != null -> { connection.play(listOf(task), 0); onPlayStarted() }
                                else -> menuFor = task
                            }
                        },
                        onLongClick = { if (selecting) toggle(task.id) else menuFor = task },
                        onCancel = { scope.launch { repository.cancel(task.id) } },
                        onRetry = { scope.launch { repository.retry(task.id) } },
                        onPause = { scope.launch { repository.pause(task.id) } },
                        onResume = { scope.launch { repository.resume(task.id) } },
                        onRedownloadVideo = { redownload(listOf(task), "video") },
                        onRedownloadAudio = { redownload(listOf(task), "audio") },
                        onClear = { removeFromList(listOf(task)) }
                    )
                }
            }
        }
        if (!selecting) {
            HapipButton(
                onClick = { pasteLastLink() },
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = if (design.nav != NavStyle.CLASSIC_BAR) 100.dp else 12.dp).fillMaxWidth()
            ) { Text("تنزيل آخر رابط منسوخ") }
        }
    }

    // ---- long-press menu
    menuFor?.let { t ->
        val done = t.status == "Completed" && t.destinationUri != null
        val running = t.status in ACTIVE
        val isAudio = t.mediaType.startsWith("audio")
        val entries = ArrayList<MenuEntry>()
        fun item(label: String, danger: Boolean = false, action: () -> Unit) { entries += MenuEntry(label, danger, action) }
        if (done) {
            item("تشغيل") { connection.play(listOf(t), 0); onPlayStarted() }
            item("فتح في مشغّل آخر") {
                try { context.startActivity(LibraryFiles.viewIntent(context, t.destinationUri!!, t.mediaType)) } catch (e: Exception) { message = "لا يوجد تطبيق يفتح هذا الملف" }
            }
            item("مشاركة الملف") {
                try { context.startActivity(LibraryFiles.shareIntent(context, t.destinationUri!!, t.mediaType)) } catch (e: Exception) { message = "تعذّرت المشاركة" }
            }
            item("فتح مجلد التنزيل") {
                try {
                    context.startActivity(LibraryFiles.folderIntent(isAudio, DownloadSettings.treeUri(context, isAudio)))
                } catch (e: Exception) { message = "تعذّر فتح المجلد. افتح تطبيق الملفات واذهب إلى " + (if (isAudio) "Music/HapipTube" else "Movies/HapipTube") }
            }
            item("تحويل على الهاتف (قص / ضغط / استخراج صوت)") { editing = t }
        }
        if (t.status == "Downloading" || t.status == "Queued" || t.status == "Resolving" || t.status == "Retrying") {
            item("إيقاف مؤقت") { scope.launch { repository.pause(t.id) } }
        }
        if (t.status == "Paused") item("استئناف") { scope.launch { repository.resume(t.id) } }
        if (running || t.status == "Paused") item("إيقاف وإلغاء") { scope.launch { repository.cancel(t.id) } }
        if (t.status == "Failed" || t.status == "Cancelled") item("إعادة المحاولة") { scope.launch { repository.retry(t.id) } }
        if (t.sourceUrl.startsWith("http")) {
            item("تنزيل مرة أخرى كفيديو") { redownload(listOf(t), "video") }
            item("تنزيل مرة أخرى كصوت MP3") { redownload(listOf(t), "audio") }
            item("تغيير الصيغة أو الجودة…") { qualityUrl = t.sourceUrl }
        }
        item("تحديد عدة عناصر") { selected = setOf(t.id) }
        item("إزالة من القائمة (الملف يبقى على الهاتف)") { removeFromList(listOf(t)) }
        item("حذف من القائمة والهاتف نهائيًا", danger = true) { deleteFor = listOf(t) }

        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(t.title ?: t.sourceUrl, maxLines = 2) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    entries.forEach { e ->
                        TextButton(onClick = { menuFor = null; e.action() }, modifier = Modifier.fillMaxWidth()) {
                            Text(e.label, modifier = Modifier.fillMaxWidth(), color = if (e.danger) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { menuFor = null }) { Text("إغلاق") } }
        )
    }

    // ---- delete-from-phone warning
    deleteFor?.let { list ->
        val files = list.count { it.status == "Completed" && it.destinationUri != null }
        AlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text("حذف نهائي؟") },
            text = { Text(if (files > 0) "سيُحذف $files ملف من الهاتف نهائيًا ولا يمكن استرجاعه، ويُزال من القائمة والمكتبة." else "سيُزال من القائمة.") },
            confirmButton = {
                TextButton(onClick = { val l = list; deleteFor = null; selected = emptySet(); deleteEverywhere(l) }) {
                    Text("حذف", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteFor = null }) { Text("إلغاء") } }
        )
    }

    qualityUrl?.let { url -> QualitySheet(url = url, onDismiss = { qualityUrl = null }, onResult = { message = it }) }
    editing?.let { EditSheet(task = it, onDismiss = { editing = null }, onResult = { message = it }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskCard(
    task: DownloadTaskEntity,
    isSelected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRedownloadVideo: () -> Unit,
    onRedownloadAudio: () -> Unit,
    onClear: () -> Unit
) {
    val total = task.bytesTotal
    val done = task.bytesDownloaded
    val speed = rememberSpeedBps(done, task.status == "Downloading")
    Card(modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TaskThumbnail(task.thumbnailUrl, task.mediaType.startsWith("audio"), Modifier.width(104.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(task.title ?: task.sourceUrl, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                Text(
                    statusLabel(task) + when (task.mediaType) {
                        "audio" -> " · MP3"
                        "audio_m4a" -> " · M4A"
                        "audio_x" -> " · " + (task.outputFormat ?: "").uppercase()
                        else -> task.quality?.let { " · $it" } ?: ""
                    },
                    style = MaterialTheme.typography.bodySmall
                )

                if (task.status == "Downloading" || task.status == "Paused" || task.status == "Retrying") {
                    if (total != null && total > 0) {
                        val fraction = (done.toFloat() / total).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        Text("${(fraction * 100).toInt()}% · ${formatBytes(done)} من ${formatBytes(total)}", style = MaterialTheme.typography.bodySmall)
                        if (speed > 0) {
                            val left = (total - done).coerceAtLeast(0)
                            Text("${formatSpeed(speed)} · متبقي ${formatEta(left / speed)} (${formatBytes(left)})", style = MaterialTheme.typography.bodySmall)
                        }
                    } else if (task.status == "Downloading") {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(formatBytes(done) + if (speed > 0) " · ${formatSpeed(speed)}" else "", style = MaterialTheme.typography.bodySmall)
                    }
                }

                if (task.status == "Completed") {
                    Text(
                        formatBytes(total ?: done) + " · " + if (task.destinationUri?.contains("/Android/data/") == true) "في مجلد التطبيق الخاص" else "في مكتبة الجهاز",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (!selecting) when (task.status) {
                    "Queued", "Resolving", "Downloading", "Retrying" ->
                        Row {
                            TextButton(onClick = onPause) { Text("إيقاف مؤقت") }
                            TextButton(onClick = onCancel) { Text("إيقاف") }
                        }
                    "Verifying" -> TextButton(onClick = onCancel) { Text("إلغاء") }
                    "Paused" ->
                        Row {
                            TextButton(onClick = onResume) { Text("استئناف") }
                            TextButton(onClick = onCancel) { Text("إلغاء") }
                            TextButton(onClick = onClear) { Text("مسح") }
                        }
                    "Failed", "Cancelled" ->
                        Row {
                            TextButton(onClick = onRetry) { Text("إعادة المحاولة") }
                            TextButton(onClick = onClear) { Text("مسح") }
                        }
                    "Completed" ->
                        Row {
                            TextButton(onClick = onRedownloadVideo) { Text("فيديو ↻") }
                            TextButton(onClick = onRedownloadAudio) { Text("صوت ↻") }
                        }
                }
            }
            if (selecting) Checkbox(checked = isSelected, onCheckedChange = null)
        }
    }
}

private fun statusLabel(task: DownloadTaskEntity): String = when (task.status) {
    "Queued" -> "في الانتظار"
    "Resolving" -> "جارٍ قراءة الرابط"
    "Downloading" -> "جارٍ التنزيل"
    "Verifying" -> "جارٍ الدمج/المعالجة"
    "Paused" -> "متوقف مؤقتًا"
    "Retrying" -> "إعادة محاولة بعد خطأ في الشبكة"
    "Completed" -> "تم"
    "Cancelled" -> "أُلغي"
    "Failed" -> "فشل" + when (task.errorCode) {
        "ExtractionFailed" -> " (تعذّر استخراج الرابط)"
        "LoginRequired" -> " (الموقع يطلب تسجيل الدخول)"
        "Private" -> " (المحتوى خاص)"
        "GeoBlocked" -> " (غير متاح في بلدك)"
        "Unavailable" -> " (الفيديو غير متاح أو حُذف)"
        "RateLimited" -> " (الموقع رفض الطلبات مؤقتًا، حاول لاحقًا)"
        "EngineBroken" -> " (الموقع غيّر طريقته، حدّث المحرك من الإعدادات)"
        "EngineMissing" -> " (المحرك العالمي غير متاح على هذا الجهاز)"
        "UnsupportedLink" -> " (الرابط لا يحتوي فيديو)"
        "IsPlaylist" -> " (الرابط قائمة، الصقه مرة أخرى وسيُنزَّل كقائمة)"
        "EncodingFailed" -> " (فشل تحويل MP3)"
        "Mp3Unavailable" -> " (ترميز MP3 غير متاح على هذا الجهاز، نزّل الصوت الأصلي M4A)"
        "NoMatchingStream" -> " (لا توجد جودة مناسبة لهاتفك لهذا الرابط)"
        "MergeFailed" -> " (تعذّر دمج الصورة مع الصوت)"
        "NoSpace" -> " (المساحة لا تكفي)"
        "Network" -> " (الشبكة)"
        else -> ""
    }
    else -> task.status
}
