package com.hapiptube.app.ui.screens

import com.hapiptube.app.ui.design.HapipButton

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.hapiptube.app.data.connectors.ConnectorOrigin
import com.hapiptube.app.data.connectors.ConnectorStore
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.dp
import com.hapiptube.app.ui.design.Accent
import com.hapiptube.app.ui.design.DesignId
import com.hapiptube.app.ui.design.HomeMode
import com.hapiptube.app.ui.design.ShareMode
import com.hapiptube.app.ui.design.ThemeMode
import com.hapiptube.app.ui.design.UiSettings
import com.hapiptube.app.ui.theme.Hapip

/**
 * Settings tab (first slice: appearance, home content, share behaviour, updates, sources). The remaining groups
 * (storage folders, download rules, developer card, settings backup...) arrive in the settings phase.
 */
private class SettingsPageInfo(val key: String, val title: String, val subtitle: String)

private val PAGES = listOf(
    SettingsPageInfo("look", "المظهر", "التصميم والسمة واللون والأيقونة ومحتوى الرئيسية"),
    SettingsPageInfo("downloads", "التنزيلات", "مجلدات الحفظ والتنزيل عبر الواي فاي فقط"),
    SettingsPageInfo("links", "الروابط والمشاركة", "المشاركة من التطبيقات واقتراح الحافظة والإشعار السريع"),
    SettingsPageInfo("privacy", "الخصوصية والأمان", "قفل التطبيق وما يُحفظ وما لا يُحفظ"),
    SettingsPageInfo("updates", "التحديثات والمصادر", "تحديث التطبيق والموصّلات والمنصات المدعومة"),
    SettingsPageInfo("backup", "النسخ الاحتياطي", "حفظ الإعدادات واستعادتها"),
    SettingsPageInfo("health", "صحة التطبيق", "فحص الجهاز وتقرير الأخطاء"),
    SettingsPageInfo("about", "عن التطبيق", "النسخة والتراخيص وبطاقة المطوّر")
)

/** Settings: a main page of section buttons; each button opens a page holding only that section's options. */
@Composable
fun SettingsScreen() {
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(enabled = page != null) { page = null }
    val current = PAGES.firstOrNull { it.key == page }
    if (current == null) SettingsHome { page = it } else SettingsPage(current) { page = null }
}

@Composable
private fun SettingsHome(onOpen: (String) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Text("الإعدادات", style = MaterialTheme.typography.titleLarge) }
        PAGES.forEach { info ->
            item {
                androidx.compose.material3.Card(Modifier.fillMaxWidth().clickable { onOpen(info.key) }) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(info.title, style = MaterialTheme.typography.titleMedium)
                        Text(info.subtitle, style = MaterialTheme.typography.bodySmall, color = Hapip.extras.palette.muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(info: SettingsPageInfo, onBack: () -> Unit) {
    val design by UiSettings.design.collectAsState()
    val mode by UiSettings.mode.collectAsState()
    val accent by UiSettings.accent.collectAsState()
    val home by UiSettings.home.collectAsState()
    val share by UiSettings.share.collectAsState()
    val clip by UiSettings.clipboardDetect.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.IconButton(onClick = onBack) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                }
                Text(info.title, style = MaterialTheme.typography.titleLarge)
            }
        }
        when (info.key) {
            "look" -> {
                group("التصميم")
                DesignId.entries.forEach { d -> choice(d.arabicName, design == d) { UiSettings.setDesign(d) } }

                group("السمة")
                ThemeMode.entries.forEach { m -> choice(m.arabicName, mode == m) { UiSettings.setMode(m) } }

                group("اللون المميز")
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Accent.entries.forEach { a ->
                            val selected = (accent ?: Accent.defaultFor(design)) == a
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(a.color)
                                    .then(if (selected) Modifier.border(3.dp, Hapip.extras.palette.text, CircleShape) else Modifier)
                                    .clickable { UiSettings.setAccent(a) }
                            )
                        }
                        Text("افتراضي التصميم", color = Hapip.extras.accent, modifier = Modifier.clickable { UiSettings.setAccent(null) }.padding(8.dp))
                    }
                }

                group("محتوى الرئيسية")
                HomeMode.entries.sortedBy { it.code }.forEach { m -> choice(m.arabicName, home == m) { UiSettings.setHome(m) } }

                iconSection()
            }
            "downloads" -> { storageSection(); batterySection() }
            "links" -> {
                group("الروابط المشاركة من تطبيقات أخرى")
                ShareMode.entries.forEach { m -> choice(m.arabicName, share == m) { UiSettings.setShare(m) } }
                item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("اقتراح الرابط المنسوخ عند فتح التطبيق", Modifier.weight(1f))
                        Switch(checked = clip, onCheckedChange = { UiSettings.setClipboardDetect(it) })
                    }
                }
                quickNotificationSection()
            }
            "privacy" -> {
                lockSection()
                accountsSection()
                privacySection()
            }
            "updates" -> {
                group("التحديثات")
                item { UpdateCard() }
                engineSection()
                sourcesSection()
                connectorsSection()
            }
            "backup" -> backupSection()
            "health" -> healthSection()
            "about" -> {
                licensesSection()
                aboutSection()
            }
            else -> Unit
        }
    }
}

internal fun LazyListScope.group(title: String) {
    item { Text(title, style = MaterialTheme.typography.titleMedium, color = Hapip.extras.accent, modifier = Modifier.padding(top = 14.dp)) }
}

internal fun LazyListScope.choice(label: String, selected: Boolean, onClick: () -> Unit) {
    item {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onClick)
            Text(label)
        }
    }
}

private fun LazyListScope.connectorsSection() {
    group("الموصّلات (تيك توك، إنستجرام، فيسبوك، X)")
    item { ConnectorsCard() }
}

@Composable
private fun ConnectorsCard() {
    val store = ConnectorStore.getInstance(LocalContext.current)
    val scope = rememberCoroutineScope()
    var infos by remember { mutableStateOf(store.infos()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        infos.forEach { c ->
            Text("${c.displayName} · الإصدار ${c.version} · ${if (c.origin == ConnectorOrigin.UPDATED) "محدَّث" else "مدمج"}")
        }
        Text("تجريبية: لم تُختبر على جهاز حقيقي بعد، وقد تتوقف عندما يغيّر الموقع طريقته.", color = Hapip.extras.palette.muted)
        HapipButton(enabled = !busy, onClick = {
            busy = true; status = null
            scope.launch {
                val r = store.refresh()
                infos = store.infos(); busy = false
                status = buildString {
                    if (r.updated.isNotEmpty()) append("تم تحديث: ${r.updated.joinToString("، ")}. ")
                    if (r.needsAppUpdate.isNotEmpty()) append("تحديثات تحتاج نسخة أحدث من التطبيق: ${r.needsAppUpdate.joinToString("، ")}. ")
                    if (r.errors.isNotEmpty()) append(r.errors.joinToString(". "))
                    if (isEmpty()) append("كل شيء محدَّث.")
                }
            }
        }) { Text(if (busy) "جارٍ الفحص…" else "فحص التحديثات") }
        status?.let { Text(it) }
    }
}
