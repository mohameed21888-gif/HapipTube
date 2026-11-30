package com.hapiptube.app.data.update

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data object Disabled : UpdateUiState
    data class Available(val offer: UpdateOffer) : UpdateUiState
    /** [progress] 0..1, or -1 when the size is unknown. */
    data class Downloading(val offer: UpdateOffer, val progress: Float) : UpdateUiState
    /** APK is downloaded and verified; the screen launches the installer (needs an Activity context). */
    data class ReadyToInstall(val offer: UpdateOffer, val apkPath: String) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

/** Single source of truth for the update flow; the UI only observes [state] and calls the three actions. */
object UpdateManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state

    private var job: Job? = null
    private var autoChecked = false
    /** Set when the user dismisses the dialog so it does not reappear until the next launch. */
    private val _dialogDismissed = MutableStateFlow(false)
    val dialogDismissed: StateFlow<Boolean> = _dialogDismissed

    /** Called once per app launch; silent on every outcome except "an update exists". */
    fun checkOnLaunch() {
        if (autoChecked) return
        autoChecked = true
        check()
    }

    fun check() {
        if (_state.value is UpdateUiState.Checking || _state.value is UpdateUiState.Downloading) return
        _dialogDismissed.value = false
        _state.value = UpdateUiState.Checking
        job = scope.launch {
            _state.value = when (val r = UpdateChecker.check()) {
                UpdateCheckResult.Disabled -> UpdateUiState.Disabled
                UpdateCheckResult.UpToDate -> UpdateUiState.UpToDate
                is UpdateCheckResult.Available -> UpdateUiState.Available(r.offer)
                is UpdateCheckResult.Failed -> UpdateUiState.Error(r.message)
            }
        }
    }

    fun download(context: Context) {
        // Starts from an offer, or retries the last offer after a failed download.
        val offer = (_state.value as? UpdateUiState.Available)?.offer
            ?: if (_state.value is UpdateUiState.Error) lastOffer else null
        if (offer == null) return
        lastOffer = offer
        val appContext = context.applicationContext
        _state.value = UpdateUiState.Downloading(offer, 0f)
        job = scope.launch {
            val result = UpdateInstaller.download(appContext, offer) { p ->
                _state.value = UpdateUiState.Downloading(offer, p)
            }
            _state.value = when (result) {
                is UpdateInstaller.DownloadResult.Ready -> UpdateUiState.ReadyToInstall(offer, result.file.absolutePath)
                is UpdateInstaller.DownloadResult.Failed -> UpdateUiState.Error(result.message)
            }
        }
    }

    private var lastOffer: UpdateOffer? = null

    fun cancelDownload() {
        job?.cancel()
        val offer = lastOffer
        _state.value = if (offer != null) UpdateUiState.Available(offer) else UpdateUiState.Idle
    }

    fun dismissDialog() { _dialogDismissed.value = true }
}
