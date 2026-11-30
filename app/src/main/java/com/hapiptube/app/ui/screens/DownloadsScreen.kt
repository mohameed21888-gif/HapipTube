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
 * Phase 4 downloads tab: paste a link, pick video/MP3, watch the queue. Functional, not final design
 * (the visual identity pass owns styling). A video link creates one task; a playlist link creates one per video.
 */
@Composable
fun DownloadsScreen() {
    val repository = DownloadRepository.getInstance(LocalContext.current)
    val tasks by repository.observeAll().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()

    var url by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // A link shared/opened from another app pre-fills the field; the user still chooses video or MP3.
    val sharedLink by SharedLinkInbox.link.collectAsState()
    LaunchedEffect(sharedLink) {
        sharedLink?.let {
            url = it
            message = null
            SharedLinkInbox.consume()
        }
    }

    fun submit(mediaType: String) {
        if (url.isBlank() || busy) return
        busy = true
        message = null
        scope.launch {
            try {
                message = when (val result = repository.enqueueFromUrl(url, mediaType)) {
                    is DownloadRepository.EnqueueResult.Unsupported ->
                        "الرابط ده مش مدعوم (لازم رابط فيديو أو قائمة تشغيل من مصدر مدعوم)"
                    is DownloadRepository.EnqueueResult.KnownUnsupported ->
                        "${result.displayName} مش مدعوم حاليًا (مفيش محرك استخراج ليه). المدعوم: يوتيوب، ساوندكلاود، باندكامب"
                    is DownloadRepository.EnqueueResult.Single -> {
                        url = ""
                        "اتضاف للطابور"
                    }
                    is DownloadRepository.EnqueueResult.Batch -> {
                        url = ""
                        "اتضاف ${result.count} عنصر للطابور" +
                            if (result.truncated) " (الحد الأقصى، باقي القائمة لم يُضَف)" else ""
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                message = "مشكلة في الاتصال، جرّب تاني"
            } catch (e: Exception) {
                message = "تعذّر قراءة الرابط"
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("الصق رابط فيديو أو قائمة تشغيل") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { submit("video") }, enabled = !busy && url.isNotBlank()) { Text("تنزيل فيديو") }
            OutlinedButton(onClick = { submit("audio") }, enabled = !busy && url.isNotBlank()) { Text("استخراج MP3") }
            TextButton(onClick = { scope.launch { repository.clearFinished() } }) { Text("مسح المنتهي") }
        }
        message?.let { Text(it) }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tasks, key = { it.id }) { task ->
                TaskCard(
                    task = task,
                    onCancel = { scope.launch { repository.cancel(task.id) } },
                    onRetry = { scope.launch { repository.retry(task.id) } }
                )
            }
        }
    }
}

@Composable
private fun TaskCard(task: DownloadTaskEntity, onCancel: () -> Unit, onRetry: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(task.title ?: task.sourceUrl, maxLines = 2)
            Text(statusLabel(task) + if (task.mediaType == "audio") " · MP3" else "")

            if (task.status == "Completed") {
                Text(
                    if (task.destinationUri?.startsWith("content:") == true) "محفوظ في مكتبة الجهاز (HapipTube)"
                    else "محفوظ في مجلد التطبيق الخاص (أندرويد أقدم من 10)"
                )
            }

            val total = task.bytesTotal
            if (task.status == "Downloading" && total != null && total > 0) {
                LinearProgressIndicator(
                    progress = { (task.bytesDownloaded.toFloat() / total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            when (task.status) {
                "Queued", "Resolving", "Downloading", "Verifying", "Retrying" ->
                    TextButton(onClick = onCancel) { Text("إلغاء") }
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
    "Verifying" -> "جارٍ التحقق/المعالجة"
    "Retrying" -> "إعادة محاولة بعد خطأ في الشبكة"
    "Completed" -> "تم"
    "Cancelled" -> "أُلغي"
    "Failed" -> "فشل" + when (task.errorCode) {
        "ExtractionFailed" -> " (تعذّر استخراج الرابط)"
        "EncodingFailed" -> " (فشل تحويل MP3)"
        "NoMatchingStream" -> " (مفيش جودة متاحة للتنزيل المباشر)"
        "Network" -> " (الشبكة)"
        else -> ""
    }
    else -> task.status
}
