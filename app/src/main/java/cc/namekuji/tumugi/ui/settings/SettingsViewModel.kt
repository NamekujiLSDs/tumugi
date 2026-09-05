package cc.namekuji.tumugi.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.BookRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class SettingsViewModel(private val repository: BookRepository) : ViewModel() {

    val appSettings: StateFlow<AppSettings> = repository.appSettings
        .map { it ?: AppSettings() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _cacheSize = MutableStateFlow("計算中...")
    val cacheSize: StateFlow<String> = _cacheSize.asStateFlow()

    fun updateSettings(settings: AppSettings) {
        viewModelScope.launch {
            repository.updateAppSettings(settings)
        }
    }

    fun calculateCacheSize(context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            val sizeBytes = getFolderSize(context.cacheDir)
            val sizeStr = formatSize(sizeBytes)
            _cacheSize.value = sizeStr
        }
    }

    fun clearCache(context: Context) {
        viewModelScope.launch {
            repository.clearAllCaches()
            calculateCacheSize(context)
        }
    }

    fun cleanupOrphanedCovers(context: Context, onResult: (Int) -> Unit) {
        viewModelScope.launch {
            val count = repository.cleanupOrphanedCache()
            calculateCacheSize(context)
            onResult(count)
        }
    }

    /**
     * 重複して登録された書籍の統合、および実体が存在しないゴースト書籍のクリーンアップを実行する。
     * 【設計意図】
     * ユーザーが設定画面のメンテナンスメニューから直接ライブラリの整合性修復を実行できるようにします。
     */
    fun cleanupDuplicatesAndMissing(onResult: (merged: Int, cleaned: Int) -> Unit) {
        viewModelScope.launch {
            val (merged, cleaned) = repository.cleanupDuplicatesAndMissingBooks()
            onResult(merged, cleaned)
        }
    }

    fun factoryReset(context: Context) {
        viewModelScope.launch {
            repository.updateAppSettings(AppSettings())
            calculateCacheSize(context)
        }
    }

    fun resetReadingStats() {
        viewModelScope.launch {
            val current = appSettings.value
            val reset = current.copy(
                statsReadingTimeToday = 0L,
                statsReadingTimeYesterday = 0L,
                statsReadingTimeCumulative = 0L,
                statsReadCharacters = 0L,
                statsReadingTimeHistoryJson = "{}"
            )
            repository.updateAppSettings(reset)
        }
    }

    suspend fun exportBackup(context: Context, uri: Uri): Boolean {
        return try {
            val json = repository.exportBackupJson()
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun importBackup(context: Context, uri: Uri): Boolean {
        val success = try {
            val json = context.contentResolver.openInputStream(uri)?.use { ins ->
                ins.bufferedReader().use { it.readText() }
            } ?: throw Exception("Read failed")
            repository.importBackupJson(json)
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
        if (success) {
            calculateCacheSize(context)
        }
        return success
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
        return if (mb > 1.0) {
            String.format("%.2f MB", mb)
        } else if (kb > 1.0) {
            String.format("%.2f KB", kb)
        } else {
            String.format("%d Bytes", bytes)
        }
    }
}
