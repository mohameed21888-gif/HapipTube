package com.hapiptube.app.ui.screens

import com.hapiptube.app.ui.design.HapipButton
import com.hapiptube.app.ui.design.HapipOutlinedButton

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hapiptube.app.data.update.UpdateInstaller
import com.hapiptube.app.data.update.UpdateManager
import com.hapiptube.app.data.update.UpdateOffer
import com.hapiptube.app.data.update.UpdateUiState
import java.io.File

private fun sizeText(bytes: Long): String =
    if (bytes <= 0) "" else " (" + String.format(java.util.Locale.US, "%.1f", bytes / 1048576.0) + " MB)"

/** Opens the system installer, or the one-time "install unknown apps" setting first if it was never allowed. */
private fun launchInstall(context: Context, apkPath: String) {
    try {
        if (UpdateInstaller.needsInstallPermission(context)) {
            context.startActivity(UpdateInstaller.permissionSettingsIntent(context))
            Toast.makeText(context, "اسمح بالتثبيت من HapipTube ثم ارجع واضغط تثبيت تاني", Toast.LENGTH_LONG).show()
        } else {
            context.startActivity(UpdateInstaller.installIntent(context, File(apkPath)))
        }
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "لم يعثر الجهاز على شاشة التثبيت", Toast.LENGTH_LONG).show()
    }
}

/** Shown on launch only when a newer version exists; "Later" hides it until the next launch. */
@Composable
fun UpdateDialog() {
    val context = LocalContext.current
    val state by UpdateManager.state.collectAsState()
    val dismissed by UpdateManager.dialogDismissed.collectAsState()
    LaunchedEffect(Unit) { UpdateManager.checkOnLaunch() }

    if (dismissed) return
    when (val s = state) {
        is UpdateUiState.Available -> AlertDialog(
            onDismissRequest = { UpdateManager.dismissDialog() },
            title = { Text("تحديث جديد متاح") },
            text = { Text("الإصدار ${s.offer.versionCode}" + sizeText(s.offer.sizeBytes)) },
            confirmButton = { HapipButton(onClick = { UpdateManager.download(context) }) { Text("تحميل") } },
            dismissButton = { TextButton(onClick = { UpdateManager.dismissDialog() }) { Text("بعدين") } }
        )
        is UpdateUiState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("جاري تحميل التحديث") },
            text = {
                if (s.progress >= 0f) LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            },
            confirmButton = { TextButton(onClick = { UpdateManager.cancelDownload() }) { Text("إلغاء") } }
        )
        is UpdateUiState.ReadyToInstall -> AlertDialog(
            onDismissRequest = { UpdateManager.dismissDialog() },
            title = { Text("التحديث جاهز") },
            text = { Text("هيتفتح مثبّت أندرويد. بياناتك هتفضل زي ما هي.") },
            confirmButton = { HapipButton(onClick = { launchInstall(context, s.apkPath) }) { Text("تثبيت") } },
            dismissButton = { TextButton(onClick = { UpdateManager.dismissDialog() }) { Text("بعدين") } }
        )
        else -> Unit
    }
}

/** Manual version of the same flow, kept on the settings tab for when the launch check was missed or failed. */
@Composable
fun UpdateCard() {
    val context = LocalContext.current
    val state by UpdateManager.state.collectAsState()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("تحديث التطبيق")
            when (val s = state) {
                UpdateUiState.Idle -> Text("لم يتم الفحص بعد")
                UpdateUiState.Checking -> Text("جاري الفحص…")
                UpdateUiState.UpToDate -> Text("أنت على أحدث إصدار")
                UpdateUiState.Disabled -> Text("بُنيت هذه النسخة محليًا بلا مستودع تحديث، لذلك الفحص متوقف")
                is UpdateUiState.Available -> OfferRow(s.offer)
                is UpdateUiState.Downloading -> {
                    Text("جاري التحميل…")
                    if (s.progress >= 0f) LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { UpdateManager.cancelDownload() }) { Text("إلغاء") }
                }
                is UpdateUiState.ReadyToInstall -> {
                    Text("التحديث جاهز للتثبيت")
                    HapipButton(onClick = { launchInstall(context, s.apkPath) }) { Text("تثبيت") }
                }
                is UpdateUiState.Error -> Text(s.message)
            }
            if (state !is UpdateUiState.Checking && state !is UpdateUiState.Downloading && state !is UpdateUiState.Disabled) {
                HapipOutlinedButton(onClick = { UpdateManager.check() }) { Text("افحص التحديثات") }
            }
        }
    }
}

@Composable
private fun OfferRow(offer: UpdateOffer) {
    val context = LocalContext.current
    Text("إصدار جديد ${offer.versionCode}" + sizeText(offer.sizeBytes))
    HapipButton(onClick = { UpdateManager.download(context) }) { Text("تحميل") }
}
