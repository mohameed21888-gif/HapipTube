package com.hapiptube.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.hapiptube.app.data.download.Mp3Quality
import com.hapiptube.app.data.download.QualityPlanner
import com.hapiptube.app.ui.theme.Hapip
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Plain-Arabic names for resolutions (D-016 item 1: simplified quality names). */
fun friendlyQualityName(height: Int): String = when {
    height >= 2160 -> "فائقة (4K)"
    height >= 1440 -> "عالية جدًا (2K)"
    height >= 1080 -> "عالية (Full HD)"
    height >= 720 -> "جيدة (HD)"
    height >= 480 -> "متوسطة"
    height >= 360 -> "خفيفة"
    else -> "منخفضة"
}

/** The user-facing sentence for the outcome of enqueuing (shared by the app and the share sheet). */
fun enqueueMessage(result: DownloadRepository.EnqueueResult): String = when (result) {
    is DownloadRepository.EnqueueResult.Unsupported -> "هذا الرابط غير مدعوم. المطلوب رابط فيديو أو قائمة تشغيل من مصدر مدعوم."
    is DownloadRepository.EnqueueResult.KnownUnsupported -> "${result.displayName} غير مدعوم حاليًا. المدعوم: يوتيوب، ساوندكلاود، باندكامب، تيك توك، إنستجرام، فيسبوك، X."
    is DownloadRepository.EnqueueResult.Single -> "أُضيف إلى قائمة التنزيل"
    is DownloadRepository.EnqueueResult.Batch ->
        "أُضيف ${result.count} عنصرًا إلى قائمة التنزيل" + if (result.truncated) " (الحد الأقصى، ولم تُضَف بقية القائمة)" else ""
}

/**
 * Bottom sheet that turns a link into a download: video (with the qualities this phone can play, marked) or audio
 * (MP3 / original M4A). Used by the home tab, the browser, and the share window shown over other apps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySheet(url: String, onDismiss: () -> Unit, onResult: (String) -> Unit, onPlayStarted: (() -> Unit)? = null) {
    val appContext = LocalContext.current
    val repository = DownloadRepository.getInstance(LocalContext.current)
    val scope = rememberCoroutineScope()

    var loading by remember(url) { mutableStateOf(true) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    var prepared by remember(url) { mutableStateOf<DownloadRepository.Prepared?>(null) }
    var tab by remember(url) { mutableStateOf("video") }
    var videoChoice by remember(url) { mutableStateOf<String?>(null) }
    var audioChoice by remember(url) { mutableStateOf("audio") }
    var mp3Kbps by remember(url) { mutableStateOf(Mp3Quality.DEFAULT) }
    var busy by remember(url) { mutableStateOf(false) }

    LaunchedEffect(url) {
        loading = true; error = null
        try {
            val p = repository.prepare(url)
            prepared = p
            when (p) {
                is DownloadRepository.Prepared.Single -> {
                    videoChoice = QualityPlanner.defaultPlan(p.plans)?.label
                    if (p.plans.isEmpty()) tab = "audio" // nothing playable as video: offer audio instead of a dead end
                }
                is DownloadRepository.Prepared.Unsupported -> error = "هذا الرابط غير مدعوم. المطلوب رابط فيديو أو قائمة تشغيل."
                is DownloadRepository.Prepared.KnownUnsupported -> error = "${p.displayName} غير مدعوم حاليًا."
                is DownloadRepository.Prepared.Playlist -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            error = "مشكلة في الاتصال، حاول مرة أخرى"
        } catch (e: com.hapiptube.app.data.extractor.MediaExtractorAdapter.ExtractionFailedException) {
            error = e.message?.takeIf { it.isNotBlank() }?.let { "تعذّر قراءة الرابط: $it" } ?: "تعذّر قراءة الرابط"
        } catch (e: Exception) {
            error = "تعذّر قراءة الرابط"
        } finally {
            loading = false
        }
    }

    var streaming by remember(url) { mutableStateOf(false) }

    /** Plays without downloading: [wantVideo] uses a ready-made picture+sound file when the source has one, else sound only. */
    fun playNow(wantVideo: Boolean) {
        if (streaming) return
        streaming = true
        scope.launch {
            try {
                val target = repository.streamTarget(url)
                val option = (if (wantVideo) target?.video else null) ?: target?.audio ?: target?.video
                if (target == null || option == null) {
                    error = "لا يتوفر بث مباشر لهذا الرابط. جرّب التنزيل."
                } else {
                    com.hapiptube.app.player.PlayerConnection.getInstance(appContext).playStream(target.title, target.thumbnailUrl, option)
                    if (wantVideo && target.video == null) onResult("الفيديو غير متاح للبث المباشر، يُشغَّل كصوت")
                    onPlayStarted?.invoke()
                    onDismiss()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                error = "مشكلة في الاتصال، حاول مرة أخرى"
            } catch (e: com.hapiptube.app.data.extractor.MediaExtractorAdapter.ExtractionFailedException) {
                error = e.message?.takeIf { it.isNotBlank() }?.let { "تعذّر قراءة الرابط: $it" } ?: "تعذّر قراءة الرابط"
            } catch (e: Exception) {
                error = "تعذّر التشغيل المباشر"
            } finally {
                streaming = false
            }
        }
    }

    fun confirm() {
        if (busy) return
        busy = true
        val type = if (tab == "video") "video" else audioChoice
        val quality = if (tab == "video") videoChoice else if (audioChoice == "audio") mp3Kbps.toString() else null
        scope.launch {
            try {
                onResult(enqueueMessage(repository.enqueueFromUrl(url, type, quality)))
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                error = "مشكلة في الاتصال، حاول مرة أخرى"
            } catch (e: com.hapiptube.app.data.extractor.MediaExtractorAdapter.ExtractionFailedException) {
                error = e.message?.takeIf { it.isNotBlank() }?.let { "تعذّر قراءة الرابط: $it" } ?: "تعذّر قراءة الرابط"
            } catch (e: Exception) {
                error = "تعذّر قراءة الرابط"
            } finally {
                busy = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Hapip.extras.palette.surface
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("اختر الجودة", style = MaterialTheme.typography.titleLarge)
            Text(url, maxLines = 1, color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)

            when {
                loading -> Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                }
                error != null && prepared !is DownloadRepository.Prepared.Single && prepared !is DownloadRepository.Prepared.Playlist ->
                    Text(error ?: "", color = MaterialTheme.colorScheme.error)
                else -> {
                    val single = prepared as? DownloadRepository.Prepared.Single
                    if (prepared is DownloadRepository.Prepared.Playlist) {
                        Text("قائمة تشغيل: سيُنزَّل كل فيديو بأفضل جودة يناسب هاتفك (حتى 1080p).", color = Hapip.extras.palette.muted)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = tab == "video", onClick = { tab = "video" }, label = { Text("فيديو") })
                        FilterChip(selected = tab == "audio", onClick = { tab = "audio" }, label = { Text("صوت") })
                    }
                    if (tab == "video") {
                        if (single != null) {
                            if (single.plans.isEmpty()) Text("لا توجد جودة فيديو مناسبة لهذا الرابط. جرّب الصوت.", color = Hapip.extras.palette.muted)
                            single.plans.forEach { plan ->
                                OptionRow(
                                    title = "${friendlyQualityName(plan.height)} · ${plan.label}",
                                    subtitle = plan.extension.uppercase() + if (plan.fitsDevice) "" else " · قد لا يعمل بسلاسة على هاتفك",
                                    tag = if (plan.fitsDevice) "يناسب هاتفك" else null,
                                    selected = videoChoice == plan.label,
                                    onClick = { videoChoice = plan.label }
                                )
                            }
                        }
                    } else {
                        Mp3Quality.CHOICES.forEach { k ->
                            OptionRow("MP3 ${k}kbps", Mp3Quality.describe(k) + " · متوافق مع كل الأجهزة، يُحوَّل على هاتفك", null, audioChoice == "audio" && mp3Kbps == k) {
                                audioChoice = "audio"; mp3Kbps = k
                            }
                        }
                        OptionRow("M4A الأصلي", "أفضل جودة بلا تحويل وأسرع", null, audioChoice == "audio_m4a") { audioChoice = "audio_m4a" }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { confirm() },
                        enabled = !busy && (tab == "audio" || videoChoice != null || prepared is DownloadRepository.Prepared.Playlist),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (busy) "جارٍ الإضافة…" else "تنزيل") }
                    if (onPlayStarted != null && prepared !is DownloadRepository.Prepared.Playlist) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            androidx.compose.material3.OutlinedButton(onClick = { playNow(true) }, enabled = !streaming, modifier = Modifier.weight(1f)) {
                                Text(if (streaming) "جارٍ التجهيز…" else "تشغيل بدون تنزيل")
                            }
                            androidx.compose.material3.OutlinedButton(onClick = { playNow(false) }, enabled = !streaming, modifier = Modifier.weight(1f)) {
                                Text("تشغيل كصوت")
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun OptionRow(title: String, subtitle: String, tag: String?, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) Hapip.extras.palette.surface2 else Hapip.extras.palette.surface,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onClick)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Hapip.extras.palette.muted)
            }
            if (tag != null) Text(tag, style = MaterialTheme.typography.labelMedium, color = Hapip.extras.accent)
        }
    }
}
