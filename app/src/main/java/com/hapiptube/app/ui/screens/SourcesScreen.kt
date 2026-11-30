package com.hapiptube.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hapiptube.app.data.sources.Capability
import com.hapiptube.app.data.sources.Source
import com.hapiptube.app.data.sources.SourceRegistry

/** Lists every source with its Capability Manifest and, honestly, whether it was ever tested on a device. */
@Composable
fun SourcesScreen() {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        UpdateCard()
        Text("المصادر")
        Text("بنعلن دعم أي مصدر بس بعد ما يتجرّب فعليًا على جهاز. الحالة الحالية موضّحة تحت كل مصدر.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(SourceRegistry.all, key = { it.id }) { source -> SourceCard(source) }
        }
    }
}

@Composable
private fun SourceCard(source: Source) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(source.displayName)
            Text(
                when {
                    !source.supported -> "غير مدعوم حاليًا"
                    source.verifiedOnDevice -> "مدعوم ومُختبَر على جهاز"
                    else -> "مدعوم في الكود، لم يُختبر على جهاز بعد"
                }
            )
            if (source.supported) {
                Text(source.capabilities.joinToString(" · ") { capabilityLabel(it) })
            }
            Text(source.notes)
        }
    }
}

private fun capabilityLabel(capability: Capability): String = when (capability) {
    Capability.STREAM_VIDEO -> "فيديو"
    Capability.STREAM_AUDIO -> "صوت"
    Capability.DOWNLOAD -> "تنزيل"
    Capability.PLAYLIST -> "قوائم"
}
