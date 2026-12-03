package com.hapiptube.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import com.hapiptube.app.ui.theme.Hapip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hapiptube.app.data.download.DownloadRepository
import com.hapiptube.app.data.local.DownloadTaskEntity
import com.hapiptube.app.data.sources.SharedLinkInbox
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Downloads tab: the queue (progress, pause/resume, cancel, retry). Adding downloads happens from Home / the share
 * sheet / the browser through the quality sheet, so there is no input field here any more.
 */
@Composable
fun DownloadsScreen() {
    val repository = DownloadRepository.getInstance(LocalContext.current)
    val tasks by repository.observeAll().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("التنزيلات", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { scope.launch { repository.clearFinished() } }) { Text("مسح الفاشل والملغي") }
        }
        if (tasks.isEmpty()) {
            Text("لا توجد تنزيلات. الصق رابطًا من الرئيسية لتبدأ.", color = Hapip.extras.palette.muted)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 120.dp)) {
            items(tasks, key = { it.id }) { task ->
                TaskCard(
                    task = task,
                    onCancel = { scope.launch { repository.cancel(task.id) } },
                    onRetry = { scope.launch { repository.retry(task.id) } },
                    onPause = { scope.launch { repository.pause(task.id) } },
                    onResume = { scope.launch { repository.resume(task.id) } }
                )
            }
        }
    }
}

@Composable
private fun TaskCard(task: DownloadTaskEntity, onCancel: () -> Unit, onRetry: () -> Unit, onPause: () -> Unit, onResume: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(task.title ?: task.sourceUrl, maxLines = 2)
            Text(
                statusLabel(task) + when (task.mediaType) {
                    "audio" -> " · MP3"
                    "audio_m4a" -> " · M4A"
                    else -> task.quality?.let { " · $it" } ?: ""
                }
            )

            if (task.status == "Completed") {
                Text(
                    if (task.destinationUri?.contains("/Android/data/") == true)
                        "محفوظ في مجلد التطبيق الخاص — اسمح للتطبيق بالوصول للتخزين ليظهر في مكتبة الجهاز"
                    else "محفوظ في مكتبة الجهاز (HapipTube)"
                )
            }

            val total = task.bytesTotal
            if ((task.status == "Downloading" || task.status == "Paused") && total != null && total > 0) {
                LinearProgressIndicator(
                    progress = { (task.bytesDownloaded.toFloat() / total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            when (task.status) {
                "Queued", "Resolving", "Downloading", "Retrying" ->
                    Row {
                        TextButton(onClick = onPause) { Text("إيقاف مؤقت") }
                        TextButton(onClick = onCancel) { Text("إلغاء") }
                    }
                "Verifying" -> TextButton(onClick = onCancel) { Text("إلغاء") }
                "Paused" ->
                    Row {
                        TextButton(onClick = onResume) { Text("استئناف") }
                        TextButton(onClick = onCancel) { Text("إلغاء") }
                    }
                "Failed", "Cancelled" ->
                    TextButton(onClick = onRetry) { Text("إعادة المحاولة") }
            }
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
