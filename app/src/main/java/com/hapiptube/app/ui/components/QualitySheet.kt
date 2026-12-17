package com.hapiptube.app.ui.components

import com.hapiptube.app.ui.design.HapipButton
import com.hapiptube.app.ui.design.hapipPanel
import com.hapiptube.app.ui.design.HapipOutlinedButton

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import com.hapiptube.app.data.download.DeviceProfile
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
    is DownloadRepository.EnqueueResult.Duplicate -> if (result.finished) "سبق تنزيل هذا الفيديو" else "هذا الفيديو قيد التنزيل بالفعل"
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
    var audioTrackId by remember(url) { mutableStateOf<String?>(null) }
    var mp3Kbps by remember(url) { mutableStateOf(Mp3Quality.DEFAULT) }
    var busy by remember(url) { mutableStateOf(false) }
    // One "format" button (Batch 2b): the name of the chosen format is all it shows. Defaults: MP4 for video, MP3 for audio.
    val universal = remember(url) { repository.usesUniversalEngine(url) }   // extra formats need the universal engine's converter
    var videoFormat by remember(url) { mutableStateOf("mp4") }
    var audioX by remember(url) { mutableStateOf("opus") }
    var formatMenu by remember(url) { mutableStateOf(false) }
    var playlistQuality by remember(url) { mutableStateOf<String?>(null) }
    var duplicate by remember(url) { mutableStateOf<DownloadRepository.EnqueueResult.Duplicate?>(null) }

    LaunchedEffect(url) {
        loading = true; error = null
        try {
            val p = repository.prepare(url)
            prepared = p
            when (p) {
                is DownloadRepository.Prepared.Single -> {
                    // D-041: the quality is chosen by hand for every download; nothing is pre-selected.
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

    fun confirm(allowDuplicate: Boolean = false) {
        if (busy) return
        busy = true
        val dlTab = if (tab == "lang") "video" else tab   // the language tab only picks the sound track; it downloads as video
        val type = if (dlTab == "video") "video" else audioChoice
        val isList = prepared is DownloadRepository.Prepared.Playlist
        val quality = if (dlTab == "video") (if (isList) playlistQuality else videoChoice) else if (audioChoice == "audio") mp3Kbps.toString() else null
        val outputFormat = when {
            dlTab == "video" -> videoFormat.takeIf { it == "mkv" && universal }
            audioChoice == "audio_x" -> audioX
            else -> null
        }
        scope.launch {
            try {
                val result = repository.enqueueFromUrl(url, type, quality, allowDuplicate, outputFormat, audioTrackId)
                if (result is DownloadRepository.EnqueueResult.Duplicate) {
                    duplicate = result   // ask the user instead of silently downloading the same video again
                } else {
                    onResult(enqueueMessage(result))
                    onDismiss()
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
                busy = false
            }
        }
    }

    duplicate?.let { dup ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { duplicate = null },
            title = { Text(if (dup.finished) "سبق تنزيل هذا الفيديو" else "هذا الفيديو قيد التنزيل") },
            text = { Text(if (dup.finished) "هل تريد تنزيله مرة أخرى؟ ستحصل على نسخة ثانية." else "هو في قائمة التنزيل الآن. هل تريد إضافة نسخة ثانية؟") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { duplicate = null; confirm(allowDuplicate = true) }) { Text("نزّل مرة أخرى") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { duplicate = null; onDismiss() }) { Text("إلغاء") }
            }
        )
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
                    val shownPlans = single?.let { sg -> audioTrackId?.let { sg.plansByTrack[it] } ?: sg.plans }.orEmpty()
                                        if (prepared is DownloadRepository.Prepared.Playlist) {
                        Text(
                            "قائمة تشغيل: تُنزَّل في مجلد باسمها، فيديو بعد فيديو بالترتيب (الأقدم رقم 1). اختر الجودة مرة واحدة تُطبَّق على الكل.",
                            color = Hapip.extras.palette.muted
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        FilterChip(selected = tab == "video", onClick = { tab = "video" }, label = { Text("فيديو") })
                        FilterChip(selected = tab == "audio", onClick = { tab = "audio" }, label = { Text("صوت") })
                        if (single != null && single.audioTracks.isNotEmpty()) {
                            FilterChip(selected = tab == "lang", onClick = { tab = "lang" }, label = { Text("اللغات") })
                        }
                        Spacer(Modifier.weight(1f))
                        val formatName = if (tab != "audio") videoFormat.uppercase()
                            else when (audioChoice) { "audio" -> "MP3"; "audio_m4a" -> "M4A"; else -> audioX.uppercase() }
                        Box {
                            HapipOutlinedButton(onClick = { formatMenu = true }) { Text(formatName) }
                            androidx.compose.material3.DropdownMenu(expanded = formatMenu, onDismissRequest = { formatMenu = false }) {
                                val names: List<Pair<String, () -> Unit>> =
                                    if (tab != "audio") buildList {
                                        add("MP4" to { videoFormat = "mp4" })
                                        if (universal) add("MKV" to { videoFormat = "mkv" })
                                    } else buildList {
                                        add("MP3" to { audioChoice = "audio" })
                                        add("M4A" to { audioChoice = "audio_m4a" })
                                        if (universal) listOf("OPUS", "FLAC", "WAV").forEach { f -> add(f to { audioChoice = "audio_x"; audioX = f.lowercase() }) }
                                    }
                                names.forEach { (label, pick) ->
                                    androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, onClick = { pick(); formatMenu = false })
                                }
                            }
                        }
                    }
                    if (tab == "lang" && single != null) {
                        Text("هذا الفيديو له أكثر من مسار صوت. الأصلي هو الافتراضي، واختيارك يُطبَّق على تنزيل الفيديو أو الصوت.", color = Hapip.extras.palette.muted)
                        single.audioTracks.forEach { t ->
                            val selected = audioTrackId == t.id || (audioTrackId == null && t.original)
                            OptionRow(t.label, if (t.original) "المسار الأصلي للفيديو" else "مسار صوت بديل", null, selected) {
                                audioTrackId = if (t.original) null else t.id
                                // qualities differ per language: keep the choice if still offered, else fall back to the default
                                val np = audioTrackId?.let { single.plansByTrack[it] } ?: single.plans
                                if (np.none { it.label == videoChoice }) videoChoice = null
                            }
                        }
                        Text("بعد الاختيار ارجع إلى «فيديو» أو «صوت» ثم اضغط تنزيل.", color = Hapip.extras.palette.muted)
                    } else if (tab == "video") {
                        if (prepared is DownloadRepository.Prepared.Playlist) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf<String?>(null, "1080p", "720p", "480p", "360p").forEach { q ->
                                    FilterChip(selected = playlistQuality == q, onClick = { playlistQuality = q }, label = { Text(q ?: "الأفضل") })
                                }
                            }
                        }
                        if (single != null) {
                            if (shownPlans.isEmpty()) Text("لا توجد جودة فيديو مناسبة لهذا الرابط. جرّب الصوت.", color = Hapip.extras.palette.muted)
                            shownPlans.forEach { plan ->
                                OptionRow(
                                    title = "${friendlyQualityName(plan.height)} · ${plan.label}",
                                    subtitle = plan.extension.uppercase() +
                                        (plan.approxBytes?.let { " · " + formatBytes(it) } ?: "") +
                                        DeviceProfile.fit(plan.video).let { f -> if (f == DeviceProfile.Fit.GOOD) "" else " · " + DeviceProfile.describe(f) },
                                    tag = DeviceProfile.tag(DeviceProfile.fit(plan.video)),
                                    selected = videoChoice == plan.label,
                                    onClick = { videoChoice = plan.label }
                                )
                            }
                        }
                    } else {
                        if (audioChoice == "audio") {
                            Mp3Quality.CHOICES.forEach { k ->
                                OptionRow("MP3 ${k}kbps", Mp3Quality.describe(k) + (single?.durationSeconds?.takeIf { it > 0 }?.let { " · ≈ " + formatBytes(k * 125L * it) } ?: "") + " · مناسبة لهاتفك (MP3 يعمل على كل الأجهزة)", null, mp3Kbps == k) {
                                    mp3Kbps = k
                                }
                            }
                        } else {
                            Text(
                                (if (audioChoice == "audio_m4a") "M4A: أفضل جودة متاحة بلا فقد إضافي وأسرع." else "${audioX.uppercase()}: يُحوَّل على الهاتف بأعلى جودة متاحة.") +
                                    " " + audioVerdict(audioChoice, audioX),
                                color = Hapip.extras.palette.muted
                            )
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(4.dp))
                    HapipButton(
                        onClick = { confirm() },
                        enabled = !busy && (tab == "audio" || videoChoice != null || prepared is DownloadRepository.Prepared.Playlist),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (busy) "جارٍ الإضافة…" else "تنزيل") }
                    if (onPlayStarted != null && prepared !is DownloadRepository.Prepared.Playlist) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            HapipOutlinedButton(onClick = { playNow(true) }, enabled = !streaming, modifier = Modifier.weight(1f)) {
                                Text(if (streaming) "جارٍ التجهيز…" else "تشغيل بدون تنزيل")
                            }
                            HapipOutlinedButton(onClick = { playNow(false) }, enabled = !streaming, modifier = Modifier.weight(1f)) {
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

/** Whether this phone can play the chosen audio format (read from the device probe). */
private fun audioVerdict(choice: String, ext: String): String {
    val mime = when {
        choice == "audio_m4a" -> "audio/mp4a-latm"
        ext == "opus" -> "audio/opus"
        ext == "flac" -> "audio/flac"
        else -> return "مناسبة لهاتفك."
    }
    return if (DeviceProfile.audioFit(mime) == DeviceProfile.Fit.GOOD) "مناسبة لهاتفك." else "ربما غير مناسبة: هاتفك لا يشغّل هذا الصوت مباشرة."
}

@Composable
private fun OptionRow(title: String, subtitle: String, tag: String?, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().hapipPanel(MaterialTheme.shapes.medium, selected).clickable(onClick = onClick)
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
