package com.hapiptube.app.ui.components

import com.hapiptube.app.ui.design.HapipButton

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.hapiptube.app.data.download.DownloadRepository
import com.hapiptube.app.data.download.MediaStorePublisher
import com.hapiptube.app.data.local.DownloadTaskEntity
import com.hapiptube.app.edit.EditRequest
import com.hapiptube.app.edit.MediaEditor
import com.hapiptube.app.ui.theme.Hapip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class EditKind(val label: String) { TRIM("قص"), COMPRESS("ضغط"), AUDIO("استخراج الصوت") }

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** Edit a finished download: trim, compress (smaller video) or keep only the sound. The original is never changed. */
@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun EditSheet(task: DownloadTaskEntity, onDismiss: () -> Unit, onResult: (String) -> Unit) {
    val context = LocalContext.current
    val repository = DownloadRepository.getInstance(context)
    val scope = rememberCoroutineScope()
    val isAudioItem = task.mediaType.startsWith("audio")
    val source = task.destinationUri?.let { if (it.startsWith("content:")) Uri.parse(it) else Uri.fromFile(File(it)) }

    var kind by remember { mutableStateOf(EditKind.TRIM) }
    var durationMs by remember { mutableStateOf(0L) }
    var range by remember { mutableStateOf(0f..1f) }
    var height by remember { mutableIntStateOf(720) }
    var progress by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(source) { if (source != null) durationMs = MediaEditor.durationMs(context, source) }

    fun start() {
        val src = source ?: return
        val request: EditRequest = when (kind) {
            EditKind.TRIM -> EditRequest.Trim((range.start * durationMs).toLong(), (range.endInclusive * durationMs).toLong())
            EditKind.COMPRESS -> EditRequest.Compress(height)
            EditKind.AUDIO -> EditRequest.ExtractAudio
        }
        running = true; error = null; progress = 0
        job = scope.launch {
            try {
                val result = MediaEditor.run(context, src, request) { progress = it }
                val baseTitle = task.title ?: "HapipTube"
                val name = "$baseTitle (${result.suffix}).${result.extension}"
                val published = withContext(Dispatchers.IO) {
                    try {
                        MediaStorePublisher.publish(context, result.file, name, result.mimeType, result.isAudio)
                    } finally {
                        result.file.delete()
                    }
                }
                repository.addLocalResult("$baseTitle (${result.suffix})", published, if (result.isAudio) "audio_m4a" else "video", result.suffix, task.sourceUrl)
                onResult("تم حفظ النسخة الجديدة في المكتبة")
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "تعذّر تنفيذ التعديل"
                running = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = { job?.cancel(); onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("تعديل: " + (task.title ?: ""), style = MaterialTheme.typography.titleMedium, maxLines = 2)
            Text("يُحفظ الناتج كملف جديد ويبقى الأصلي كما هو.", color = Hapip.extras.palette.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditKind.entries.filter { !(isAudioItem && it != EditKind.TRIM) }.forEach { k ->
                    FilterChip(selected = kind == k, onClick = { if (!running) kind = k }, label = { Text(k.label) })
                }
            }
            when (kind) {
                EditKind.TRIM -> if (durationMs > 0) {
                    Text("من ${clock((range.start * durationMs).toLong())} إلى ${clock((range.endInclusive * durationMs).toLong())}")
                    RangeSlider(value = range, onValueChange = { if (!running) range = it }, modifier = Modifier.fillMaxWidth())
                    Text("القص يعيد ترميز المقطع، فقد يأخذ وقتًا أطول من مدة المقطع في الهواتف البطيئة.", color = Hapip.extras.palette.muted)
                } else Text("تعذّر قراءة مدة الملف.")
                EditKind.COMPRESS -> {
                    listOf(720 to "720p (جيدة، حجم أصغر)", 480 to "480p (متوسطة)", 360 to "360p (أصغر حجم)").forEach { (h, label) ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            RadioButton(selected = height == h, onClick = { if (!running) height = h })
                            Text(label)
                        }
                    }
                }
                EditKind.AUDIO -> Text("يحفظ الصوت فقط بصيغة M4A (AAC).")
            }
            if (running) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                Text("جارٍ التنفيذ… $progress%")
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            HapipButton(
                onClick = { if (running) { job?.cancel(); running = false } else start() },
                enabled = source != null && (kind != EditKind.TRIM || durationMs > 0)
            ) { Text(if (running) "إلغاء" else "ابدأ") }
        }
    }
}
