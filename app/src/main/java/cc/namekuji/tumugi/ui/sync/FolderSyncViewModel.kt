package cc.namekuji.tumugi.ui.sync

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.BookRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface SyncStatusUi {
    data object Idle : SyncStatusUi
    data class Running(val isRescan: Boolean) : SyncStatusUi
    data class Completed(val count: Int, val isRescan: Boolean) : SyncStatusUi
    data class Error(val isRescan: Boolean, val detail: String?) : SyncStatusUi
}

class FolderSyncViewModel(private val repository: BookRepository) : ViewModel() {

    val appSettings: StateFlow<AppSettings> = repository.appSettings
        .map { it ?: AppSettings() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val isScanning: StateFlow<Boolean> = repository.isScanning
    val scanProgress: StateFlow<String?> = repository.scanProgress

    private val _syncStatus = MutableStateFlow<SyncStatusUi>(SyncStatusUi.Idle)
    val syncStatus: StateFlow<SyncStatusUi> = _syncStatus.asStateFlow()

    fun addSourceFolder(uri: Uri) {
        viewModelScope.launch {
            val uriStr = uri.toString()
            repository.mutateAppSettings { current ->
                if (current.bookSourceFolderUris.contains(uriStr)) {
                    current
                } else {
                    current.copy(bookSourceFolderUris = current.bookSourceFolderUris + uriStr)
                }
            }
        }
    }

    fun removeSourceFolder(uriStr: String) {
        viewModelScope.launch {
            repository.mutateAppSettings { current ->
                current.copy(bookSourceFolderUris = current.bookSourceFolderUris - uriStr)
            }
        }
    }

    fun startScan() {
        if (isScanning.value) return
        viewModelScope.launch {
            _syncStatus.value = SyncStatusUi.Running(isRescan = false)
            try {
                val result = repository.scanFolders()
                _syncStatus.value = result.fold(
                    onSuccess = { count -> SyncStatusUi.Completed(count, isRescan = false) },
                    onFailure = { e -> SyncStatusUi.Error(isRescan = false, detail = e.localizedMessage) }
                )
            } catch (e: Exception) {
                _syncStatus.value = SyncStatusUi.Error(isRescan = false, detail = e.localizedMessage)
            }
        }
    }

    fun startReScanFromScratch() {
        if (isScanning.value) return
        viewModelScope.launch {
            _syncStatus.value = SyncStatusUi.Running(isRescan = true)
            try {
                val result = repository.reScanFromScratch()
                _syncStatus.value = result.fold(
                    onSuccess = { count -> SyncStatusUi.Completed(count, isRescan = true) },
                    onFailure = { e -> SyncStatusUi.Error(isRescan = true, detail = e.localizedMessage) }
                )
            } catch (e: Exception) {
                _syncStatus.value = SyncStatusUi.Error(isRescan = true, detail = e.localizedMessage)
            }
        }
    }
}
