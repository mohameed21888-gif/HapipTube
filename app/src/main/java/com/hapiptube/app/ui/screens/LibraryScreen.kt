package com.hapiptube.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.hapiptube.app.data.library.Playlist
import com.hapiptube.app.data.library.PlaylistStore
import com.hapiptube.app.data.library.Playlists
import com.hapiptube.app.data.local.DownloadTaskEntity
import com.hapiptube.app.player.PlayerConnection
import com.hapiptube.app.player.PlayerPrefs
import com.hapiptube.app.ui.components.EditSheet
import com.hapiptube.app.ui.theme.Hapip

private enum class Sort(val label: String) { NEWEST("الأحدث"), OLDEST("الأقدم"), TITLE("الاسم") }
private enum class Filter(val label: String) { ALL("الكل"), VIDEO("فيديو"), AUDIO("صوت"), FAVORITES("المفضلة"), PLAYLISTS("القوائم") }

private fun typeLabel(t: DownloadTaskEntity): String = when (t.mediaType) {
    "audio" -> "صوت · MP3" + (t.requestedQuality?.toIntOrNull()?.let { " $it" } ?: "")
    "audio_m4a" -> "صوت · M4A"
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

    fun updatePlaylists(next: List<Playlist>) { playlists = next; store.save(next) }

    val tasks = loadedTasks
    if (tasks == null) { Text("جارٍ التحميل…", Modifier.padding(16.dp)); return }

    val done = tasks.filter { it.status == "Completed" && it.destinationUri != null }
    val byId = done.associateBy { it.id }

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
            Text("المكتبة فارغة. نزّل شيئًا من الرئيسية وسيظهر هنا.")
            return@Column
        }
        if (filter != Filter.PLAYLISTS) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("ابحث في مكتبتك") }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Filter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f; openPlaylistId = null }, label = { Text(f.label) })
            }
        }
        if (filter != Filter.PLAYLISTS) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Sort.entries.forEach { s -> FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) }) }
            }
        }

        if (filter == Filter.PLAYLISTS && openPlaylist == null) {
            // ---- the list of playlists ----
            Button(onClick = { newListDialog = true }) { Text("قائمة جديدة") }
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = library.isNotEmpty(), onClick = { connection.play(library, 0); onPlayStarted() }) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Text("تشغيل الكل")
                }
                OutlinedButton(enabled = library.isNotEmpty(), onClick = { connection.play(library.shuffled(), 0); onPlayStarted() }) {
                    Icon(Icons.Filled.Shuffle, contentDescription = null)
                    Text("عشوائي")
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { message = null }) }
            if (library.isEmpty()) Text(if (filter == Filter.PLAYLISTS) "هذه القائمة فارغة." else "لا توجد نتائج.")
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(library, key = { _, task -> task.id }) { index, task ->
                    var menu by remember { mutableStateOf(false) }
                    Card(modifier = Modifier.fillMaxWidth().clickable { connection.play(library, index); onPlayStarted() }) {
                        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(task.title ?: task.sourceUrl, maxLines = 2)
                                Text(typeLabel(task))
                            }
                            IconButton(onClick = { favorites = PlayerPrefs.toggleFavorite(context, task.id) }) {
                                Icon(if (task.id in favorites) Icons.Filled.Star else Icons.Filled.StarBorder, contentDescription = "مفضلة")
                            }
                            Column {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "المزيد") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("تعديل (قص / ضغط / صوت)") }, onClick = { menu = false; editing = task })
                                    DropdownMenuItem(text = { Text("إضافة إلى قائمة") }, onClick = { menu = false; addingToPlaylist = task })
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
private fun NameDialog(title: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it.take(Playlists.MAX_NAME) }, singleLine = true, placeholder = { Text("اسم القائمة") }) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onConfirm(name) }) { Text("حفظ") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}
