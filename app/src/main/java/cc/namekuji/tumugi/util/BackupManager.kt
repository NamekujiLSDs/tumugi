package cc.namekuji.tumugi.util

import android.content.Context
import android.net.Uri
import cc.namekuji.tumugi.data.*
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * バックアップ・リストア用データ構造体
 * アプリ設定、フォルダ階層、書籍メタデータ（読書進捗・文字数・履歴含む）、しおり・メモを保持。
 */
data class BackupData(
    val version: Int = 20,
    val exportedAt: Long = System.currentTimeMillis(),
    val appSettings: AppSettings? = null,
    val folders: List<Folder> = emptyList(),
    val books: List<Book> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList()
)

/**
 * データベースの完全バックアップ（JSON出力）および復元を管理するユーティリティ。
 */
object BackupManager {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    suspend fun createBackupJson(database: AppDatabase): String = withContext(Dispatchers.IO) {
        val settings = database.appSettingsDao().getSettingsDirect()
        val folders = database.folderDao().getAllFoldersDirect()
        val books = database.bookDao().getAllBooksDirect()
        val bookmarks = database.bookDao().getAllBookmarksDirect()

        val data = BackupData(
            version = 20,
            exportedAt = System.currentTimeMillis(),
            appSettings = settings,
            folders = folders,
            books = books,
            bookmarks = bookmarks
        )
        gson.toJson(data)
    }

    suspend fun exportToFile(context: Context, database: AppDatabase, uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val json = createBackupJson(database)
            context.contentResolver.openOutputStream(uri)?.use { output ->
                OutputStreamWriter(output, Charsets.UTF_8).use { writer ->
                    writer.write(json)
                }
            } ?: return@withContext Result.failure(Exception("Cannot open destination output stream"))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun restoreFromJson(database: AppDatabase, jsonString: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val data = gson.fromJson(jsonString, BackupData::class.java)
                ?: return@withContext Result.failure(Exception("Invalid backup JSON format"))

            var restoredCount = 0

            // 1. Settings
            data.appSettings?.let {
                database.appSettingsDao().insert(it.copy(id = 1))
                restoredCount++
            }

            // 2. Folders
            for (folder in data.folders) {
                database.folderDao().insert(folder)
                restoredCount++
            }

            // 3. Books (Merge/Update progress)
            val existingBooks = database.bookDao().getAllBooksDirect().associateBy { it.id }
            for (book in data.books) {
                val existing = existingBooks[book.id]
                if (existing != null) {
                    // Update progress and metadata if existing
                    val merged = existing.copy(
                        currentChapterIndex = book.currentChapterIndex,
                        scrollPosition = book.scrollPosition,
                        readStatus = book.readStatus,
                        lastReadAt = maxOf(existing.lastReadAt, book.lastReadAt),
                        finishedAt = book.finishedAt ?: existing.finishedAt,
                        chapterProgressJson = book.chapterProgressJson,
                        isFavorite = book.isFavorite || existing.isFavorite,
                        tags = if (book.tags.isNotBlank()) book.tags else existing.tags,
                        seriesTitle = book.seriesTitle ?: existing.seriesTitle,
                        seriesNumber = book.seriesNumber ?: existing.seriesNumber,
                        publisher = book.publisher ?: existing.publisher,
                        description = book.description ?: existing.description
                    )
                    database.bookDao().update(merged)
                } else {
                    database.bookDao().insert(book)
                }
                restoredCount++
            }

            // 4. Bookmarks
            for (bookmark in data.bookmarks) {
                database.bookDao().insertBookmark(bookmark)
                restoredCount++
            }

            Result.success(restoredCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importFromFile(context: Context, database: AppDatabase, uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val jsonString = context.contentResolver.openInputStream(uri)?.use { input ->
                InputStreamReader(input, Charsets.UTF_8).use { reader ->
                    reader.readText()
                }
            } ?: return@withContext Result.failure(Exception("Cannot open backup input stream"))

            restoreFromJson(database, jsonString)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
