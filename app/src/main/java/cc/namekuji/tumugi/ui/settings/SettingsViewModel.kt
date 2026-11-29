package cc.namekuji.tumugi.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.BookRepository
import cc.namekuji.tumugi.widget.ReadingTimeWidgetProvider
import cc.namekuji.tumugi.widget.TumugiWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class SettingsViewModel(private val repository: BookRepository) : ViewModel() {

    val appSettings: StateFlow<AppSettings?> = repository.appSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _cacheSize = MutableStateFlow("計算中")
    val cacheSize: StateFlow<String> = _cacheSize.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            repository.mutateAppSettings(transform)
        }
    }

    fun calculateCacheSize(context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            val sizeBytes = getFolderSize(context.cacheDir)
            _cacheSize.value = formatSize(sizeBytes)
        }
    }

    fun clearCache(context: Context) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.clearAllCaches()
                val sizeBytes = withContext(Dispatchers.IO) { getFolderSize(context.cacheDir) }
                _cacheSize.value = formatSize(sizeBytes)
            } finally {
                _isBusy.value = false
            }
        }
    }

    /**
     * 重複して登録された書籍の統合、および実体が存在しないゴースト書籍のクリーンアップを実行する。
     */
    fun cleanupDuplicatesAndMissing(onResult: (merged: Int, cleaned: Int) -> Unit) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val (merged, cleaned) = repository.cleanupDuplicatesAndMissingBooks()
                onResult(merged, cleaned)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun factoryReset(context: Context) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.updateAppSettings(AppSettings())
                TumugiWidgetProvider.triggerUpdate(context)
                ReadingTimeWidgetProvider.triggerUpdate(context)
                val sizeBytes = withContext(Dispatchers.IO) { getFolderSize(context.cacheDir) }
                _cacheSize.value = formatSize(sizeBytes)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun resetReadingStats(context: Context) {
        viewModelScope.launch {
            repository.mutateAppSettings { current ->
                current.copy(
                    statsReadingTimeToday = 0L,
                    statsReadingTimeYesterday = 0L,
                    statsReadingTimeCumulative = 0L,
                    statsLastActiveDay = "",
                    statsReadCharacters = 0L,
                    statsReadingTimeHistoryJson = "{}"
                )
            }
            ReadingTimeWidgetProvider.triggerUpdate(context)
        }
    }

    fun exportBackup(context: Context, uri: Uri, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) {
                try {
                    val json = repository.exportBackupJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                        out.flush()
                        true
                    } ?: false
                } catch (e: Exception) {
                    e.printStackTrace()
                    false
                }
            }
            onResult(success)
        }
    }

    fun importBackup(context: Context, uri: Uri, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) {
                try {
                    val json = context.contentResolver.openInputStream(uri)?.use { ins ->
                        ins.bufferedReader().use { it.readText() }
                    } ?: return@withContext false
                    repository.importBackupJson(json)
                } catch (e: Exception) {
                    e.printStackTrace()
                    false
                }
            }
            if (success) {
                TumugiWidgetProvider.triggerUpdate(context)
                ReadingTimeWidgetProvider.triggerUpdate(context)
                calculateCacheSize(context)
            }
            onResult(success)
        }
    }

    private fun getFolderSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        var size = 0L
        val children = file.listFiles() ?: return 0L
        for (child in children) {
            size += getFolderSize(child)
        }
        return size
    }

    private fun formatSize(bytes: Long): String {
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(Locale.US, "%.2f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.2f KB", kb)
            else -> String.format(Locale.US, "%d Bytes", bytes)
        }
    }
}
