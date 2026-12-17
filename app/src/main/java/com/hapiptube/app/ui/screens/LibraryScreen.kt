package com.hapiptube.app.ui.screens

import com.hapiptube.app.ui.design.HapipButton
import com.hapiptube.app.ui.design.HapipOutlinedButton

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hapiptube.app.data.download.DownloadRepository
import com.hapiptube.app.data.library.LibraryFiles
import com.hapiptube.app.data.library.Playlist
import com.hapiptube.app.data.library.PlaylistStore
import com.hapiptube.app.data.library.Playlists
import com.hapiptube.app.data.local.DownloadTaskEntity
import com.hapiptube.app.player.PlayerConnection
import com.hapiptube.app.player.PlayerPrefs
import com.hapiptube.app.ui.components.EditSheet
import com.hapiptube.app.ui.theme.Hapip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One cached answer of "is the file still there?" for a library item. */
private class ExistsEntry(val uri: String, val present: Boolean, val checkedAt: Long)
private const val EXISTS_CACHE_MS = 30_000L

private enum class Sort(val label: String) { NEWEST("الأحدث"), OLDEST("الأقدم"), TITLE("الاسم") }
private enum class Filter(val label: String) { ALL("الكل"), VIDEO("فيديو"), AUDIO("صوت"), FAVORITES("المفضلة"), PLAYLISTS("القوائم") }

private fun typeLabel(t: DownloadTaskEntity): String = when (t.mediaType) {
    "audio" -> "صوت · MP3" + (t.requestedQuality?.toIntOrNull()?.let { " $it" } ?: "")
    "audio_m4a" -> "صوت · M4A"
    "audio_x" -> "صوت · " + (t.outputFormat ?: "").uppercase()
    else -> "فيديو" + (t.quality?.let { " · $it" } ?: "")
}

/**
 * Library tab: everything that finished downloading, with search, sort, favourites, named playlists and editing
 * (trim / compress / audio). Shuffle shuffles the list before handing it to the player (the custom player has no
 * shuffle flag). [onPlayStarted] lets the shell open the player once playback is requested.
 */
@Composable
fun LibraryScreen(onPlayStarted: () -> Unit) {
    val context = LocalContext.current
    val repository = DownloadRepository.getInstance(context)
    val connection = PlayerConnection.getInstance(context)
    val store = remember { PlaylistStore(context) }

    // null until the database has answered, so "not loaded yet" is never mistaken for "library is empty".
    val loadedTasks by repository.observeAll().collectAsState(initial = null)
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(Sort.NEWEST) }
    var filter by remember { mutableStateOf(Filter.ALL) }
    var favorites by remember { mutableStateOf(PlayerPrefs.favorites(context)) }
    var playlists by remember { mutableStateOf(store.load()) }
    var openPlaylistId by remember { mutableStateOf<Long?>(null) }
    var editing by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    var addingToPlaylist by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    var newListDialog by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf(setOf<Long>()) }
    var renaming by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    var deleting by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    val scope = rememberCoroutineScope()

    fun updatePlaylists(next: List<Playlist>) { playlists = next; store.save(next) }

    val tasks = loadedTasks
    if (tasks == null) { Text("جارٍ التحميل…", Modifier.padding(16.dp)); return }

    val done = tasks.filter { it.status == "Completed" && it.destinationUri != null }
    val byId = done.associateBy { it.id }

    // F-011: find items whose file was deleted outside the app, so playing them does not just fail.
    // The check opens each file (a ContentResolver call for MediaStore items), so it runs off the main thread and each
    // answer is cached per item for a short time: adding one download re-checks only that item, not the whole library.
    val existsCache = remember { java.util.concurrent.ConcurrentHashMap<Long, ExistsEntry>() }
    LaunchedEffect(done.map { it.id to it.destinationUri }) {
        missing = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            existsCache.keys.retainAll(done.map { it.id }.toSet())
            done.filter { t ->
                ensureActive()
                val uri = t.destinationUri!!
                val cached = existsCache[t.id]
                val present = if (cached != null && cached.uri == uri && now - cached.checkedAt < EXISTS_CACHE_MS) {
                    cached.present
                } else {
                    LibraryFiles.exists(context, uri).also { existsCache[t.id] = ExistsEntry(uri, it, now) }
                }
                !present
            }.map { it.id }.toSet()
        }
    }

    // Forget playlist entries whose download was deleted.
    LaunchedEffect(done.map { it.id }) {
        val pruned = Playlists.prune(playlists, byId.keys)
        if (pruned != playlists) updatePlaylists(pruned)
    }

    val openPlaylist = playlists.firstOrNull { it.id == openPlaylistId }
    val library: List<DownloadTaskEntity> =
        if (filter == Filter.PLAYLISTS) {
            openPlaylist?.itemIds?.mapNotNull { byId[it] } ?: emptyList()
        } else {
            done
                .filter { t ->
                    when (filter) {
                        Filter.ALL, Filter.PLAYLISTS -> true
                        Filter.VIDEO -> !t.mediaType.startsWith("audio")
                        Filter.AUDIO -> t.mediaType.startsWith("audio")
                        Filter.FAVORITES -> t.id in favorites
                    }
                }
                .filter { query.isBlank() || (it.title ?: it.sourceUrl).contains(query.trim(), ignoreCase = true) }
                .let { list ->
                    when (sort) {
                        Sort.NEWEST -> list.sortedByDescending { it.createdAt }
                        Sort.OLDEST -> list.sortedBy { it.createdAt }
                        Sort.TITLE -> list.sortedBy { (it.title ?: "").lowercase() }
                    }
                }
        }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (done.isEmpty()) {
            Text("المشغّل فارغ. نزّل شيئًا من الرئيسية وسيظهر هنا.")
            return@Column
        }
        if (filter != Filter.PLAYLISTS) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("ابحث في مكتبتك") }
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Filter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f; openPlaylistId = null }, label = { Text(f.label) })
            }
        }
        if (filter != Filter.PLAYLISTS) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Sort.entries.forEach { s -> FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) }) }
            }
        }

        if (filter == Filter.PLAYLISTS && openPlaylist == null) {
            // ---- the list of playlists ----
            HapipButton(onClick = { newListDialog = true }) { Text("قائمة جديدة") }
            if (playlists.isEmpty()) Text("لا توجد قوائم بعد. أنشئ قائمة ثم أضف إليها من القائمة ⋮ بجانب أي عنصر.", color = Hapip.extras.palette.muted)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(playlists, key = { it.id }) { p ->
                    Card(Modifier.fillMaxWidth().clickable { openPlaylistId = p.id }) {
                        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, maxLines = 1)
                                Text("${p.itemIds.count { it in byId }} عنصر", color = Hapip.extras.palette.muted)
                            }
                            IconButton(onClick = { updatePlaylists(Playlists.delete(playlists, p.id)) }) { Icon(Icons.Filled.Delete, contentDescription = "حذف القائمة") }
                        }
                    }
                }
            }
        } else {
            if (filter == Filter.PLAYLISTS && openPlaylist != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { openPlaylistId = null }) { Text("رجوع للقوائم") }
                    Text(openPlaylist.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HapipButton(enabled = library.isNotEmpty(), onClick = { connection.play(library, 0); onPlayStarted() }) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Text("تشغيل الكل")
                }
                HapipOutlinedButton(enabled = library.isNotEmpty(), onClick = { connection.play(library.shuffled(), 0); onPlayStarted() }) {
                    Icon(Icons.Filled.Shuffle, contentDescription = null)
                    Text("عشوائي")
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { message = null }) }
            if (library.isEmpty()) Text(if (filter == Filter.PLAYLISTS) "هذه القائمة فارغة." else "لا توجد نتائج.")
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 130.dp)) {
                itemsIndexed(library, key = { _, task -> task.id }) { index, task ->
                    var menu by remember { mutableStateOf(false) }
                    Card(modifier = Modifier.fillMaxWidth().clickable {
                        if (task.id in missing) message = "الملف غير موجود على الهاتف. احذفه من المشغّل من القائمة ⋮."
                        else { connection.play(library.filter { it.id !in missing }, library.filter { it.id !in missing }.indexOf(task).coerceAtLeast(0)); onPlayStarted() }
                    }) {
                        Row(Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            com.hapiptube.app.ui.components.TaskThumbnail(task.thumbnailUrl, task.mediaType.startsWith("audio"), Modifier.width(80.dp).padding(end = 10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(task.title ?: task.sourceUrl, maxLines = 2)
                                Text(typeLabel(task) + if (task.id in missing) " · الملف غير موجود" else "")
                            }
                            IconButton(onClick = { favorites = PlayerPrefs.toggleFavorite(context, task.id) }) {
                                Icon(if (task.id in favorites) Icons.Filled.Star else Icons.Filled.StarBorder, contentDescription = "مفضلة")
                            }
                            Column {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "المزيد") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("تعديل (قص / ضغط / صوت)") }, onClick = { menu = false; editing = task })
                                    DropdownMenuItem(text = { Text("إضافة إلى قائمة") }, onClick = { menu = false; addingToPlaylist = task })
                                    if (task.id !in missing) {
                                        DropdownMenuItem(text = { Text("مشاركة الملف") }, onClick = {
                                            menu = false
                                            try { context.startActivity(LibraryFiles.shareIntent(context, task.destinationUri!!, task.mediaType)) }
                                            catch (e: Exception) { message = "تعذّرت المشاركة" }
                                        })
                                    }
                                    DropdownMenuItem(text = { Text("إعادة تسمية") }, onClick = { menu = false; renaming = task })
                                    DropdownMenuItem(text = { Text(if (task.id in missing) "إزالة من المشغّل" else "حذف الملف") }, onClick = { menu = false; deleting = task })
                                    if (openPlaylist != null) {
                                        DropdownMenuItem(text = { Text("تحريك لأعلى") }, onClick = { menu = false; updatePlaylists(Playlists.move(playlists, openPlaylist.id, task.id, -1)) })
                                        DropdownMenuItem(text = { Text("تحريك لأسفل") }, onClick = { menu = false; updatePlaylists(Playlists.move(playlists, openPlaylist.id, task.id, 1)) })
                                        DropdownMenuItem(text = { Text("إزالة من القائمة") }, onClick = { menu = false; updatePlaylists(Playlists.remove(playlists, openPlaylist.id, task.id)) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renaming?.let { t ->
        NameDialog(title = "إعادة تسمية", initial = t.title ?: "", placeholder = "الاسم", max = 120, onDismiss = { renaming = null }) { name ->
            scope.launch { repository.rename(t.id, name) }
            renaming = null
        }
    }

    deleting?.let { t ->
        val gone = t.id in missing
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(if (gone) "إزالة من المشغّل؟" else "حذف الملف؟") },
            text = { Text(if (gone) "الملف غير موجود على الهاتف، سيُزال من المشغّل والقوائم فقط." else "سيُحذف الملف من الهاتف نهائيًا ويُزال من المكتبة والقوائم.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { gone || LibraryFiles.delete(context, t.destinationUri!!) }
                        if (ok) { repository.removeFromLibrary(t.id); message = "تم" } else message = "تعذّر حذف الملف (قد يكون مملوكًا لتطبيق آخر)"
                    }
                }) { Text("نعم") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("إلغاء") } }
        )
    }

    editing?.let { EditSheet(task = it, onDismiss = { editing = null }, onResult = { message = it }) }

    if (newListDialog) {
        NameDialog(title = "قائمة جديدة", onDismiss = { newListDialog = false }) { name ->
            Playlists.create(playlists, name, System.currentTimeMillis())?.let { (next, _) -> updatePlaylists(next) }
            newListDialog = false
        }
    }

    addingToPlaylist?.let { task ->
        var creating by remember(task.id) { mutableStateOf(false) }
        if (creating) {
            NameDialog(title = "قائمة جديدة", onDismiss = { creating = false }) { name ->
                Playlists.create(playlists, name, System.currentTimeMillis())?.let { (next, created) ->
                    updatePlaylists(Playlists.add(next, created.id, task.id))
                    message = "أُضيف إلى «${created.name}»"
                }
                creating = false; addingToPlaylist = null
            }
        } else {
            AlertDialog(
                onDismissRequest = { addingToPlaylist = null },
                title = { Text("إضافة إلى قائمة") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        playlists.forEach { p ->
                            TextButton(onClick = {
                                updatePlaylists(Playlists.add(playlists, p.id, task.id))
                                message = "أُضيف إلى «${p.name}»"; addingToPlaylist = null
                            }) { Text(p.name) }
                        }
                        TextButton(onClick = { creating = true }) { Text("+ قائمة جديدة") }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { addingToPlaylist = null }) { Text("إلغاء") } }
            )
        }
    }
}

@Composable
private fun NameDialog(
    title: String, onDismiss: () -> Unit, initial: String = "", placeholder: String = "اسم القائمة", max: Int = Playlists.MAX_NAME,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it.take(max) }, singleLine = true, placeholder = { Text(placeholder) }) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onConfirm(name) }) { Text("حفظ") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}
