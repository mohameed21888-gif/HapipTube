package com.hapiptube.app.ui.screens

import com.hapiptube.app.ui.design.HapipButton

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.hapiptube.app.data.download.DownloadRepository
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.VideoCard
import com.hapiptube.app.data.local.DownloadTaskEntity
import com.hapiptube.app.data.sources.ClipboardLinkInbox
import com.hapiptube.app.data.sources.LinkExtractor
import com.hapiptube.app.data.sources.SharedLinkInbox
import com.hapiptube.app.data.sources.SourceRegistry
import com.hapiptube.app.ui.components.QualitySheet
import com.hapiptube.app.ui.components.Thumbnail
import com.hapiptube.app.ui.design.UiSettings
import com.hapiptube.app.ui.theme.Hapip
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Home tab. One smart field: a link starts the download flow (quality sheet); plain words search YouTube.
 * Which sections appear below it is the user's "home content" choice (7 modes, see HomeMode).
 */
@Composable
fun HomeTab(onOpenDownloads: () -> Unit, onPlayStarted: () -> Unit = {}) {
    val context = LocalContext.current
    val repository = DownloadRepository.getInstance(context)
    val connection = com.hapiptube.app.player.PlayerConnection.getInstance(context)
    val scope = rememberCoroutineScope()
    var cats by remember { mutableStateOf(com.hapiptube.app.data.download.TrendingCategories.selected(context)) }
    var deleteFor by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    val mode by UiSettings.home.collectAsState()
    val tasks by repository.observeAll().collectAsState(initial = emptyList())
    val clipboard = LocalClipboardManager.current

    var text by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var sheetUrl by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<VideoCard>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var trending by remember { mutableStateOf<List<VideoCard>?>(null) }
    var trendingError by remember { mutableStateOf(false) }

    // A link shared / opened from another app: show the quality sheet straight away.
    val sharedLink by SharedLinkInbox.link.collectAsState()
    LaunchedEffect(sharedLink) {
        sharedLink?.let { text = it; sheetUrl = it; SharedLinkInbox.consume() }
    }
    val clipLink by ClipboardLinkInbox.link.collectAsState()
    val detect by UiSettings.clipboardDetect.collectAsState()

    LaunchedEffect(message) { if (message != null) { delay(4000); message = null } }

    LaunchedEffect(mode.trending, cats) {
        if (mode.trending) {
            trending = null; trendingError = false
            try {
                trending = repository.trendingFor(cats)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                trendingError = true
            }
        }
    }

    fun submit() {
        val input = text.trim()
        if (input.isEmpty()) return
        val link = LinkExtractor.firstUrl(input)
        if (link != null) {
            sheetUrl = link
        } else if (mode.search) {
            searching = true; message = null
            scope.launch {
                try {
                    results = repository.search(input)
                    if (results.isNullOrEmpty()) message = "لا توجد نتائج"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    message = "مشكلة في الاتصال، حاول مرة أخرى"
                } catch (e: Exception) {
                    message = "تعذّر البحث الآن"
                } finally {
                    searching = false
                }
            }
        } else {
            message = "الصق رابط فيديو أو قائمة تشغيل"
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("ماذا تريد أن تنزّل اليوم؟", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (mode.search) "الصق رابطًا أو ابحث بالاسم، وسنجهّز لك الجودات." else "الصق رابط فيديو أو قائمة تشغيل، وسنجهّز لك الجودات.",
                    color = Hapip.extras.palette.muted
                )
            }
        }

        if (detect && clipLink != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Hapip.extras.palette.surface2)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("وجدنا رابطًا منسوخًا", style = MaterialTheme.typography.titleSmall)
                        Text(clipLink ?: "", maxLines = 1, color = Hapip.extras.palette.muted, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { val l = clipLink; ClipboardLinkInbox.dismiss(); if (l != null) { text = l; sheetUrl = l } }) { Text("تنزيل") }
                            TextButton(onClick = { ClipboardLinkInbox.dismiss() }) { Text("تجاهل") }
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(if (mode.search) "الصق رابطًا أو ابحث بالاسم" else "الصق رابط فيديو أو قائمة تشغيل") },
                leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (text.isNotEmpty()) {
                            IconButton(onClick = { text = ""; results = null; message = null }) {
                                Icon(Icons.Filled.Close, contentDescription = "مسح الحقل")
                            }
                        } else {
                            IconButton(onClick = { clipboard.getText()?.text?.let { text = it } }) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = "لصق")
                            }
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            val isLink = LinkExtractor.firstUrl(text) != null
            HapipButton(onClick = { submit() }, enabled = text.isNotBlank() && !searching, modifier = Modifier.fillMaxWidth()) {
                Text(if (isLink || !mode.search) "تنزيل" else "بحث")
            }
        }
        message?.let { item { Text(it, color = Hapip.extras.accent) } }

        if (searching) item { Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }

        results?.takeIf { it.isNotEmpty() }?.let { list ->
            item { SectionHeader("نتائج البحث", "إغلاق") { results = null } }
            items(list, key = { "r-" + it.url }) { card -> VideoRow(card) { sheetUrl = card.url } }
        }

        if (mode.recent) {
            item { SectionHeader("آخر التنزيلات", "عرض الكل", onOpenDownloads) }
            val recent = tasks.take(5)
            if (recent.isEmpty()) item { Text("لا توجد تنزيلات بعد.", color = Hapip.extras.palette.muted) }
            else items(recent, key = { "t-" + it.id }) { task ->
                RecentRow(
                    task, repository, scope,
                    // Same as the downloads tab: tap plays a finished item, long-press opens the delete choices.
                    onClick = { if (task.status == "Completed" && task.destinationUri != null) { connection.play(listOf(task), 0); onPlayStarted() } },
                    onLongClick = { deleteFor = task }
                )
            }
        }

        if (mode.trending) {
            item { SectionHeader("الرائج في مصر") }
            item {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        androidx.compose.material3.FilterChip(
                            selected = cats.isEmpty(),
                            onClick = { cats = emptySet(); com.hapiptube.app.data.download.TrendingCategories.setSelected(context, cats) },
                            label = { Text("الكل") }
                        )
                    }
                    items(com.hapiptube.app.data.download.TrendingCategories.ALL, key = { it.id }) { c ->
                        androidx.compose.material3.FilterChip(
                            selected = c.id in cats,
                            onClick = {
                                cats = if (c.id in cats) cats - c.id else cats + c.id
                                com.hapiptube.app.data.download.TrendingCategories.setSelected(context, cats)
                            },
                            label = { Text(c.label) }
                        )
                    }
                }
            }
            val list = trending
            when {
                list != null -> items(list.take(10), key = { "tr-" + it.url }) { card -> VideoRow(card) { sheetUrl = card.url } }
                trendingError -> item { Text("تعذّر تحميل الرائج الآن. تأكد من الاتصال وحاول لاحقًا.", color = Hapip.extras.palette.muted) }
                else -> item { Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            }
        }
    }

    deleteFor?.let { t ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text(t.title ?: t.sourceUrl, maxLines = 2) },
            text = { Text("إزالة من القائمة تُبقي الملف على الهاتف. الحذف النهائي يمسح الملف ولا يمكن استرجاعه.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteFor = null
                    scope.launch {
                        val gone = if (t.status == "Completed" && t.destinationUri != null)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.hapiptube.app.data.library.LibraryFiles.delete(context, t.destinationUri) }
                        else true
                        if (t.status != "Completed" && t.status != "Failed" && t.status != "Cancelled") repository.cancel(t.id)
                        repository.removeFromLibrary(t.id)
                        message = if (gone) "تم الحذف نهائيًا" else "أُزيل من القائمة، وتعذّر حذف الملف (قد يكون مملوكًا لتطبيق آخر)"
                    }
                }) { Text("حذف نهائي", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        deleteFor = null
                        scope.launch {
                            if (t.status != "Completed" && t.status != "Failed" && t.status != "Cancelled") repository.cancel(t.id)
                            repository.removeFromLibrary(t.id)
                            message = "أُزيل من القائمة"
                        }
                    }) { Text("إزالة من القائمة") }
                    TextButton(onClick = { deleteFor = null }) { Text("إلغاء") }
                }
            }
        )
    }

    sheetUrl?.let { url ->
        QualitySheet(url = url, onDismiss = { sheetUrl = null }, onResult = { message = it; text = "" }, onPlayStarted = onPlayStarted)
    }
}

@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action, style = MaterialTheme.typography.labelLarge, color = Hapip.extras.accent,
                modifier = if (onAction != null) Modifier.clickable(onClick = onAction) else Modifier
            )
        }
    }
}

@Composable
private fun VideoRow(card: VideoCard, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Thumbnail(card.thumbnailUrl, modifier = Modifier.width(120.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(card.title, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
            Text(
                listOfNotNull(card.uploader, card.durationSeconds?.let(::formatDuration)).joinToString(" · "),
                maxLines = 1, style = MaterialTheme.typography.bodySmall, color = Hapip.extras.palette.muted
            )
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun RecentRow(
    task: DownloadTaskEntity, repository: DownloadRepository, scope: kotlinx.coroutines.CoroutineScope,
    onClick: () -> Unit, onLongClick: () -> Unit
) {
    val total = task.bytesTotal
    val done = task.bytesDownloaded
    val speed = com.hapiptube.app.ui.components.rememberSpeedBps(done, task.status == "Downloading")
    Card(
        colors = CardDefaults.cardColors(containerColor = Hapip.extras.palette.surface),
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            com.hapiptube.app.ui.components.TaskThumbnail(task.thumbnailUrl, task.mediaType.startsWith("audio"), Modifier.width(88.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(task.title ?: task.sourceUrl, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                Text(
                    statusText(task) + (task.quality?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = Hapip.extras.palette.muted
                )
                if ((task.status == "Downloading" || task.status == "Paused" || task.status == "Retrying") && total != null && total > 0) {
                    val fraction = (done.toFloat() / total).coerceIn(0f, 1f)
                    androidx.compose.material3.LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${(fraction * 100).toInt()}% · ${com.hapiptube.app.ui.components.formatBytes(done)} من ${com.hapiptube.app.ui.components.formatBytes(total)}" +
                            if (speed > 0) " · ${com.hapiptube.app.ui.components.formatSpeed(speed)} · متبقي ${com.hapiptube.app.ui.components.formatEta((total - done).coerceAtLeast(0) / speed)}" else "",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else if (task.status == "Completed") {
                    Text(com.hapiptube.app.ui.components.formatBytes(total ?: done), style = MaterialTheme.typography.bodySmall)
                }
                Row {
                    when (task.status) {
                        "Queued", "Resolving", "Downloading", "Retrying" -> {
                            androidx.compose.material3.TextButton(onClick = { scope.launch { repository.pause(task.id) } }) { Text("إيقاف مؤقت") }
                            androidx.compose.material3.TextButton(onClick = { scope.launch { repository.cancel(task.id) } }) { Text("إيقاف") }
                        }
                        "Paused" -> {
                            androidx.compose.material3.TextButton(onClick = { scope.launch { repository.resume(task.id) } }) { Text("استئناف") }
                            androidx.compose.material3.TextButton(onClick = { scope.launch { repository.cancel(task.id); repository.removeFromLibrary(task.id) } }) { Text("مسح") }
                        }
                        "Failed", "Cancelled" -> {
                            androidx.compose.material3.TextButton(onClick = { scope.launch { repository.retry(task.id) } }) { Text("إعادة المحاولة") }
                            androidx.compose.material3.TextButton(onClick = { scope.launch { repository.removeFromLibrary(task.id) } }) { Text("مسح") }
                        }
                    }
                }
            }
        }
    }
}

internal fun statusText(task: DownloadTaskEntity): String = when (task.status) {
    "Queued" -> "في الانتظار"
    "Resolving" -> "جارٍ قراءة الرابط"
    "Downloading" -> if ((task.bytesTotal ?: 0L) > 0L) "جارٍ التنزيل ${(task.bytesDownloaded * 100 / task.bytesTotal!!).toInt()}%" else "جارٍ التنزيل"
    "Verifying" -> "جارٍ الدمج/المعالجة"
    "Paused" -> "متوقف مؤقتًا"
    "Retrying" -> "إعادة المحاولة"
    "Completed" -> "اكتمل"
    "Cancelled" -> "أُلغي"
    "Failed" -> "فشل"
    else -> task.status
}

internal fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
