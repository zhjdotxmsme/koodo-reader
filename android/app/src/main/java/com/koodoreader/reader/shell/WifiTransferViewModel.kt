package com.koodoreader.reader.shell

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.koodoreader.core.importer.ImportResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Drives the Wi-Fi transfer server.
 *
 * ## Lifecycle
 *
 * The server is bound while the sheet is open and stopped when it closes or
 * the ViewModel is cleared. Leaving a socket open would keep the phone
 * reachable on the network long after the user stopped thinking about it, so
 * [stop] is called on both paths.
 *
 * ## What happens to an uploaded file
 *
 * The server writes the bytes to a staging file; this ViewModel then hands
 * that file to the ordinary import pipeline — the same one the file picker
 * uses — so a book that arrived over Wi-Fi is detected, parsed, measured and
 * stored exactly like a picked one.
 */
class WifiTransferViewModel(private val app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(WifiTransferState.IDLE)
    val state: StateFlow<WifiTransferState> = _state.asStateFlow()

    private var server: WifiTransferServer? = null

    /**
     * The app's translation.
     *
     * A ViewModel is not a composable, so the lookup goes through the
     * localization singleton rather than the `t()` composable.
     */
    private val translate: (String) -> String = { key ->
        I18nState.create(app).localization.t(key)
    }

    /**
     * Start the server.
     *
     * Safe to call twice: the second call is a no-op while it is running.
     */
    fun start() {
        if (server?.isRunning == true) {
            _state.value = _state.value.copy(url = server?.url(), error = null)
            return
        }
        _state.value = _state.value.copy(isStarting = true, error = null)
        viewModelScope.launch {
            val uploads = File(app.cacheDir, "wifi-uploads").apply { mkdirs() }
            val instance = WifiTransferServer(
                uploadsDir = uploads,
                onUpload = { file, name -> handleUpload(file, name) },
            )
            val port = withContext(Dispatchers.IO) { instance.start() }
            if (port <= 0) {
                instance.stop()
                _state.value = WifiTransferState(
                    error = translate(
                        "Could not start the server — the phone has no usable " +
                            "network address on this Wi-Fi.",
                    ),
                )
                return@launch
            }
            server = instance
            _state.value = WifiTransferState(url = instance.url())
        }
    }

    /** Stop the server and clear the address. */
    fun stop() {
        server?.stop()
        server = null
        _state.value = WifiTransferState.IDLE
    }

    override fun onCleared() {
        server?.stop()
        server = null
        super.onCleared()
    }

    /**
     * Import an uploaded file through the ordinary pipeline.
     *
     * The file is deleted afterwards whatever the outcome: the copy in the
     * books directory is the one that matters, and a staging file left behind
     * would fill the cache.
     */
    private fun handleUpload(file: File, name: String) {
        viewModelScope.launch {
            val importer = AndroidBookImporter(app)
            val result = importer.importUploadedFile(file)
            file.delete()
            _state.value = _state.value.copy(
                lastUpload = name,
                error = if (result is ImportResult.Failure) {
                    ImportErrorMessages.message(result.reason, translate, result.detail)
                } else {
                    null
                },
            )
        }
    }
}
