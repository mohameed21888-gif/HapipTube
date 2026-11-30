package com.hapiptube.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hapiptube.app.data.download.DownloadRepository
import com.hapiptube.app.player.PlayerConnection

/**
 * Library tab: everything that finished downloading, tap to play. Shuffle is done here by shuffling the list
 * before handing it to the player (the custom player has no shuffle-mode flag, see HapipPlayer's notes).
 *
 * [onPlayStarted] lets the shell jump to the player tab once playback is requested.
 */
@Composable
fun LibraryScreen(onPlayStarted: () -> Unit) {
    val context = LocalContext.current
    val repository = DownloadRepository.getInstance(context)
    val connection = PlayerConnection.getInstance(context)
    val allTasks by repository.observeAll().collectAsState(initial = emptyList())
    val library = allTasks.filter { it.status == "Completed" && it.destinationUri != null }.reversed()

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (library.isEmpty()) {
            Text("المكتبة فاضية. نزّل حاجة من تبويب التنزيلات وهتظهر هنا.")
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { connection.play(library, 0); onPlayStarted() }) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Text("تشغيل الكل")
            }
            OutlinedButton(onClick = { connection.play(library.shuffled(), 0); onPlayStarted() }) {
                Icon(Icons.Filled.Shuffle, contentDescription = null)
                Text("عشوائي")
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(library, key = { _, task -> task.id }) { index, task ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { connection.play(library, index); onPlayStarted() }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(task.title ?: task.sourceUrl, maxLines = 2)
                        Text(if (task.mediaType == "audio") "صوت · MP3" else "فيديو")
                    }
                }
            }
        }
    }
}
