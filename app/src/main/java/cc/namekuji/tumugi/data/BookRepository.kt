package cc.namekuji.tumugi.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import cc.namekuji.tumugi.model.CbzParser
import cc.namekuji.tumugi.model.EpubParser
import cc.namekuji.tumugi.util.BackupData
import cc.namekuji.tumugi.widget.ReadingTimeWidgetProvider
import cc.namekuji.tumugi.widget.TumugiWidgetProvider
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.UUID

class BookRepository(
    private val context: Context,
    private val bookDao: BookDao,
    private val folderDao: FolderDao,
    private val appSettingsDao: AppSettingsDao,
    private val database: AppDatabase
) {
    private val settingsMutex = Mutex()
    private val scanMutex = Mutex()
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    @Volatile
    private var hasCompletedInitialScan = false

    // 表紙なしと判明済みの書籍IDを記憶し、毎回のスキャンで全編再パースしないようにする
    private val noCoverBookIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    val allFolders: Flow<List<Folder>> = folderDao.getAllFolders()
    val allBooks: Flow<List<Book>> = bookDao.getAllBooks()
    fun getBookByIdFlow(id: String): Flow<Book?> = bookDao.getBookByIdFlow(id)
    suspend fun getBookById(id: String): Book? = bookDao.getBookById(id)

    val appSettings: Flow<AppSettings?> = appSettingsDao.getSettings()
    suspend fun getAppSettingsDirect(): AppSettings? = appSettingsDao.getSettingsDirect()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    val scanProgress = MutableStateFlow<String?>(null)

    suspend fun updateAppSettings(settings: AppSettings) {
        settingsMutex.withLock {
            appSettingsDao.insert(settings)
        }
    }

    /**
     * AppSettings の一部フィールドを排他ロック下で安全に読み書き更新する。
     * 【設計意図】
     * 複数箇所（設定画面トグル、リーダー進捗保存、読書時間タイマー）からの同時更新による
     * スナップショット上書きロストを防ぎます。
     */
    suspend fun mutateAppSettings(transform: (AppSettings) -> AppSettings): AppSettings =
        settingsMutex.withLock {
            val current = appSettingsDao.getSettingsDirect() ?: AppSettings()
            val next = transform(current).copy(id = 1)
            appSettingsDao.insert(next)
            next
        }

    suspend fun createFolder(name: String, parentId: String?) = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@withContext
        val folder = Folder(id = UUID.randomUUID().toString(), name = trimmed, parentFolderId = parentId)
        folderDao.insert(folder)
    }

    /**
     * 指定フォルダおよび配下すべての子孫フォルダ・書籍・しおりを再帰的に削除する。
     */
    suspend fun deleteFolder(folder: Folder) = withContext(Dispatchers.IO) {
        val allFolders = folderDao.getAllFoldersDirect()
        val childrenMap = allFolders.groupBy { it.parentFolderId }
        val targetFolderIds = mutableListOf<String>()
        val visited = mutableSetOf<String>()

        fun collectDescendants(id: String) {
            if (!visited.add(id)) return
            targetFolderIds.add(id)
            childrenMap[id]?.forEach { child -> collectDescendants(child.id) }
        }
        collectDescendants(folder.id)

        for (fid in targetFolderIds) {
            val booksInFolder = bookDao.getBooksInFolderDirect(fid)
            for (b in booksInFolder) {
                deleteBookInternal(b, deleteSourceFile = false, markIgnored = true)
            }
            bookDao.deleteBooksInFolder(fid)
        }

        val folderById = allFolders.associateBy { it.id }
        for (fid in targetFolderIds) {
            folderById[fid]?.let { folderDao.delete(it) }
        }
    }

    suspend fun clearReadingHistory(book: Book) = withContext(Dispatchers.IO) {
        bookDao.update(
            book.copy(
                currentChapterIndex = 0,
                scrollPosition = 0f,
                readStatus = ReadStatus.UNREAD,
                lastReadAt = 0L,
                finishedAt = null,
                chapterProgressJson = "{}"
            )
        )
    }

    suspend fun clearAllReadingHistory() = withContext(Dispatchers.IO) {
        bookDao.clearAllReadingHistory()
        TumugiWidgetProvider.triggerUpdate(context)
    }

    /**
     * URIから書籍ファイルを内部ストレージにインポートし、DBに登録する。
     * 【設計意図】
     * 過去にインポート済みの同一書籍（同一sourceUri、同一物理パス、同一タイトル＋著者）が存在する場合に
     * 新規UUIDで多重登録されて本棚に同じ本が複数並ぶのを防ぐため、事前に既存レコードを照合します。
     */
    suspend fun importBook(
        uri: Uri,
        folderId: String?,
        sourceUri: String? = null,
        cachedBooks: MutableList<Book>? = null,
        resolvedPathCache: MutableMap<String, String?>? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        var destFile: File? = null
        var extractedCoverPath: String? = null
        try {
            val fileName = getFileName(context, uri) ?: "Unknown_${System.currentTimeMillis()}"
            val ext = File(fileName).extension.lowercase()
            val format = when (ext) {
                "epub" -> BookFormat.EPUB
                "cbz" -> BookFormat.CBZ
                else -> return@withContext Result.failure(IllegalArgumentException("Unsupported file format: $ext"))
            }

            val bookId = UUID.randomUUID().toString()
            val tempDestFile = File(context.filesDir, "books/$bookId.$ext")
            destFile = tempDestFile
            tempDestFile.parentFile?.mkdirs()

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempDestFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext Result.failure(Exception("Failed to open URI stream"))

            val filePath = tempDestFile.absolutePath

            var title = File(fileName).nameWithoutExtension
            var author = "Unknown"
            var totalChapters = 0
            var coverPath: String? = null
            var seriesTitle: String? = null
            var seriesNumber: Float? = null
            var publisher: String? = null
            var description: String? = null
            val fileSize = tempDestFile.length()

            when (format) {
                BookFormat.EPUB -> {
                    val info = EpubParser.parse(filePath, context, bookId)
                    title = info.title
                    author = info.author
                    totalChapters = info.chapters.size
                    coverPath = info.coverImagePath
                    seriesTitle = info.seriesTitle
                    seriesNumber = info.seriesNumber
                    publisher = info.publisher
                    description = info.description
                }
                BookFormat.CBZ -> {
                    val info = CbzParser.parse(context, bookId, filePath, title)
                    title = info.title
                    author = info.author ?: "Unknown"
                    totalChapters = info.imagePaths.size
                    coverPath = info.coverImagePath
                    seriesTitle = info.seriesTitle
                    seriesNumber = info.seriesNumber
                    publisher = info.publisher
                    description = info.description
                }
            }
            extractedCoverPath = coverPath

            val resolvedPath = resolvePathFromUri(uri)?.absolutePath
            val allExisting = cachedBooks ?: bookDao.getAllBooksDirect()
            val existing = findExistingBookInternal(
                sourceUriStr = sourceUri ?: uri.toString(),
                resolvedPath = resolvedPath,
                title = title,
                author = author,
                fileName = fileName,
                allBooks = allExisting,
                resolvedPathCache = resolvedPathCache
            )

            if (existing != null) {
                Log.d("BookRepository", "importBook: Duplicate book detected for '$title'. Updating existing id=${existing.id}")
                val targetFile = File(existing.filePath)
                if (tempDestFile.absolutePath != targetFile.absolutePath) {
                    targetFile.parentFile?.mkdirs()
                    if (targetFile.exists()) targetFile.delete()
                    if (!tempDestFile.renameTo(targetFile)) {
                        tempDestFile.copyTo(targetFile, overwrite = true)
                        tempDestFile.delete()
                    }
                }

                // 新しく抽出した仮UUID表紙があれば、既存IDの表紙パスへ移し替えて孤立ファイルを防ぐ
                var updatedCover = existing.coverImagePath
                if (coverPath != null) {
                    val existingCoverFile = File(context.filesDir, "covers/${existing.id}.jpg")
                    val extractedFile = File(coverPath)
                    if (extractedFile.exists() && extractedFile.absolutePath != existingCoverFile.absolutePath) {
                        existingCoverFile.parentFile?.mkdirs()
                        if (existingCoverFile.exists()) existingCoverFile.delete()
                        if (!extractedFile.renameTo(existingCoverFile)) {
                            extractedFile.copyTo(existingCoverFile, overwrite = true)
                            extractedFile.delete()
                        }
                        updatedCover = existingCoverFile.absolutePath
                    } else if (extractedFile.exists()) {
                        updatedCover = extractedFile.absolutePath
                    }
                }

                val updatedReadStatus = if (existing.readStatus == ReadStatus.COMPLETED && totalChapters > existing.totalChapters) {
                    ReadStatus.READING
                } else {
                    existing.readStatus
                }

                val updatedBook = existing.copy(
                    folderId = folderId ?: existing.folderId,
                    title = if (title != "Unknown" && title != "Unknown Title" && title.isNotBlank()) title else existing.title,
                    author = if (author != "Unknown" && author != "Unknown Author" && author.isNotBlank()) author else existing.author,
                    totalChapters = if (totalChapters > 0) totalChapters else existing.totalChapters,
                    fileSize = fileSize,
                    sourceUri = sourceUri ?: existing.sourceUri ?: uri.toString(),
                    coverImagePath = updatedCover,
                    seriesTitle = seriesTitle ?: existing.seriesTitle,
                    seriesNumber = seriesNumber ?: existing.seriesNumber,
                    publisher = publisher ?: existing.publisher,
                    description = description ?: existing.description,
                    readStatus = updatedReadStatus
                )
                bookDao.insert(updatedBook)
                noCoverBookIds.remove(existing.id)
                cachedBooks?.let { list ->
                    list.removeIf { it.id == updatedBook.id }
                    list.add(updatedBook)
                }
                return@withContext Result.success(Unit)
            }

            val book = Book(
                id = bookId,
                folderId = folderId,
                title = title,
                author = author,
                filePath = filePath,
                formatType = format,
                totalChapters = totalChapters,
                currentChapterIndex = 0,
                scrollPosition = 0f,
                readStatus = ReadStatus.UNREAD,
                lastReadAt = 0L,
                sourceUri = sourceUri,
                coverImagePath = coverPath,
                seriesTitle = seriesTitle,
                seriesNumber = seriesNumber,
                publisher = publisher,
                description = description,
                fileSize = fileSize,
                addedAt = System.currentTimeMillis()
            )
            bookDao.insert(book)
            cachedBooks?.add(book)
            Result.success(Unit)
        } catch (e: Exception) {
            destFile?.let { if (it.exists()) it.delete() }
            extractedCoverPath?.let { path -> File(path).takeIf { it.exists() }?.delete() }
            Result.failure(e)
        }
    }

    /**
     * 与えられたファイル情報から、ライブラリ内に既に存在する書籍レコードを照合する。
     * 巻数違い・続編の誤統合を防ぐため、部分一致（contains）は使用せず厳密一致のみ行う。
     */
    fun findExistingBookInternal(
        sourceUriStr: String?,
        resolvedPath: String?,
        title: String?,
        author: String?,
        fileName: String,
        allBooks: List<Book>,
        resolvedPathCache: MutableMap<String, String?>? = null
    ): Book? {
        if (!sourceUriStr.isNullOrBlank()) {
            val byUri = allBooks.firstOrNull { it.sourceUri == sourceUriStr }
            if (byUri != null) return byUri
        }

        if (!resolvedPath.isNullOrBlank()) {
            val byPath = allBooks.firstOrNull { book ->
                val uriStr = book.sourceUri ?: return@firstOrNull false
                val cached = if (resolvedPathCache != null) {
                    if (resolvedPathCache.containsKey(uriStr)) {
                        resolvedPathCache[uriStr]
                    } else {
                        val computed = resolvePathFromUri(Uri.parse(uriStr))?.absolutePath
                        resolvedPathCache[uriStr] = computed
                        computed
                    }
                } else {
                    resolvePathFromUri(Uri.parse(uriStr))?.absolutePath
                }
                cached == resolvedPath
            }
            if (byPath != null) return byPath
        }

        if (!title.isNullOrBlank() && title != "Unknown" && title != "Unknown Title" && title.length >= 2) {
            val normalizedTitle = title.trim().lowercase()
            val normalizedAuthor = author?.trim()?.lowercase() ?: ""
            val byTitleAuthor = allBooks.firstOrNull { book ->
                val bTitle = book.title.trim().lowercase()
                val bAuthor = book.author.trim().lowercase()
                bTitle == normalizedTitle &&
                    (normalizedAuthor.isBlank() || normalizedAuthor == "unknown" || normalizedAuthor == "unknown author" ||
                        bAuthor.isBlank() || bAuthor == "unknown" || bAuthor == "unknown author" || bAuthor == normalizedAuthor)
            }
            if (byTitleAuthor != null) return byTitleAuthor
        }

        val nameWithoutExt = File(fileName).nameWithoutExtension.trim().lowercase()
        if (nameWithoutExt.isNotBlank() && nameWithoutExt != "unknown") {
            val byFileName = allBooks.firstOrNull { book ->
                book.title.trim().lowercase() == nameWithoutExt
            }
            if (byFileName != null) return byFileName
        }

        return null
    }

    private val prefs by lazy {
        context.getSharedPreferences("tumugi_ignored_books", Context.MODE_PRIVATE)
    }

    private fun getIgnoredSourceUris(): MutableSet<String> {
        return prefs.getStringSet("ignored_uris", emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    private fun addIgnoredSourceUri(vararg identifiers: String) {
        val current = getIgnoredSourceUris()
        for (id in identifiers) {
            if (id.isNotBlank()) current.add(id)
        }
        prefs.edit().putStringSet("ignored_uris", current).apply()
    }

    private fun clearIgnoredSourceUris() {
        prefs.edit().remove("ignored_uris").apply()
    }

    fun isIgnored(uriStr: String, pathStr: String?): Boolean {
        val set = getIgnoredSourceUris()
        if (set.contains(uriStr)) return true
        if (pathStr != null && set.contains(pathStr)) return true
        return false
    }

    fun resolvePathFromUri(uri: Uri): File? {
        try {
            if (uri.scheme == "file") {
                return uri.path?.let { File(it) }
            }
            if (uri.scheme == "content" && uri.authority == "com.android.externalstorage.documents") {
                val docId = if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.getDocumentId(uri)
                } else if (DocumentsContract.isTreeUri(uri)) {
                    DocumentsContract.getTreeDocumentId(uri)
                } else {
                    uri.lastPathSegment
                }
                if (docId != null) {
                    val decoded = Uri.decode(docId)
                    val parts = decoded.split(":")
                    if (parts.size >= 2) {
                        val type = parts[0]
                        val relativePath = parts[1]
                        return if (type.equals("primary", ignoreCase = true)) {
                            File(android.os.Environment.getExternalStorageDirectory(), relativePath)
                        } else {
                            File("/storage/$type", relativePath)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("BookRepository", "Failed to resolve path from URI $uri: ${e.message}")
        }
        return null
    }

    /**
     * データベース内の書籍データを点検し、同一のタイトル・著者を持つ重複レコードを検出して安全に統合する。
     */
    suspend fun deduplicateAndMergeBooks(): Int = withContext(Dispatchers.IO) {
        var mergedCount = 0
        try {
            val allBooks = bookDao.getAllBooksDirect()
            if (allBooks.size <= 1) return@withContext 0

            val grouped = allBooks.groupBy { book ->
                val cleanTitle = book.title.trim().lowercase()
                val cleanAuthor = book.author.trim().lowercase()
                "$cleanTitle:::$cleanAuthor"
            }

            for ((key, group) in grouped) {
                if (group.size <= 1) continue

                Log.d("BookRepository", "deduplicateAndMergeBooks: Found ${group.size} duplicate books for key: $key")

                val sortedGroup = group.sortedWith(
                    compareByDescending<Book> { it.lastReadAt }
                        .thenByDescending { it.currentChapterIndex }
                        .thenByDescending { it.scrollPosition }
                        .thenByDescending { if (it.isFavorite) 1 else 0 }
                        .thenByDescending { if (it.sourceUri != null) 1 else 0 }
                )

                val master = sortedGroup.first()
                val duplicates = sortedGroup.drop(1)
                var updatedMaster = master

                for (dup in duplicates) {
                    val bookmarks = bookDao.getBookmarksForBookDirect(dup.id)
                    for (bm in bookmarks) {
                        bookDao.insertBookmark(bm.copy(id = UUID.randomUUID().toString(), bookId = master.id))
                    }
                    bookDao.deleteBookmarksForBook(dup.id)

                    if (updatedMaster.sourceUri.isNullOrBlank() && !dup.sourceUri.isNullOrBlank()) {
                        updatedMaster = updatedMaster.copy(sourceUri = dup.sourceUri)
                    }
                    if (!updatedMaster.isFavorite && dup.isFavorite) {
                        updatedMaster = updatedMaster.copy(isFavorite = true)
                    }

                    if (dup.filePath != master.filePath) {
                        File(dup.filePath).takeIf { it.exists() }?.delete()
                    }
                    if (dup.coverImagePath != null && dup.coverImagePath != master.coverImagePath) {
                        File(dup.coverImagePath).takeIf { it.exists() }?.delete()
                    }

                    bookDao.delete(dup)
                    mergedCount++
                }

                bookDao.insert(updatedMaster)
            }
        } catch (e: Exception) {
            Log.e("BookRepository", "deduplicateAndMergeBooks error: ${e.message}", e)
        }
        mergedCount
    }

    /**
     * プロセス起動後の初回表示時のみフォルダスキャンを実行する。
     * 画面遷移やタブ切り替えのたびに不要な再スキャンが走るのを防ぎます。
     */
    suspend fun scanFoldersIfInitial(): Result<Int> {
        if (hasCompletedInitialScan) return Result.success(0)
        hasCompletedInitialScan = true
        return scanFolders()
    }

    /**
     * 登録された外部フォルダを再帰スキャンし、書籍・フォルダ階層をローカルDBと同期する。
     */
    suspend fun scanFolders(): Result<Int> = withContext(Dispatchers.IO) {
        if (!scanMutex.tryLock()) {
            Log.d("BookRepository", "scanFolders: スキャンが既に進行中のため、重複リクエストをスキップしました")
            return@withContext Result.success(0)
        }
        hasCompletedInitialScan = true
        _isScanning.value = true
        try {
            scanProgress.value = "スキャン中"
            deduplicateAndMergeBooks()

            val settings = getAppSettingsDirect() ?: AppSettings().also { updateAppSettings(it) }
            val sourceFolderUris = settings.bookSourceFolderUris
            if (sourceFolderUris.isEmpty()) {
                cleanupMissingBooks(scannedSourceFolders = false)
                checkAndRefreshAllBooks()
                ensureCoversExtracted()
                scanProgress.value = null
                return@withContext Result.success(0)
            }

            val foundSourceUris = mutableSetOf<String>()
            val foundSourcePaths = mutableSetOf<String>()
            val foundFolderIds = mutableSetOf<String>()
            val scannedTreeUris = mutableSetOf<String>()
            val syncedBookIds = mutableSetOf<String>()
            var totalImported = 0

            val allExistingBooks = bookDao.getAllBooksDirect().toMutableList()
            val allFoldersCache = folderDao.getAllFoldersDirect().toMutableList()
            val resolvedPathCache = mutableMapOf<String, String?>()

            for (uriString in sourceFolderUris) {
                val treeUri = Uri.parse(uriString)
                try {
                    context.contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: Exception) {}

                val rootDoc = try {
                    DocumentFile.fromTreeUri(context, treeUri)
                } catch (_: Exception) {
                    null
                } ?: continue

                if (!rootDoc.exists()) continue
                scannedTreeUris.add(uriString)

                scanProgress.value = "${rootDoc.name ?: "ルート"} をスキャン中"
                val count = scanDirectoryRecursively(
                    dir = rootDoc,
                    dbParentFolderId = null,
                    foundSourceUris = foundSourceUris,
                    foundSourcePaths = foundSourcePaths,
                    foundFolderIds = foundFolderIds,
                    syncedBookIds = syncedBookIds,
                    allExistingBooks = allExistingBooks,
                    allFoldersCache = allFoldersCache,
                    resolvedPathCache = resolvedPathCache
                ) { currentDir ->
                    scanProgress.value = "${currentDir.name ?: "フォルダ"} をスキャン中"
                }
                totalImported += count
            }

            cleanupMissingBooks(
                foundSourceUris = foundSourceUris,
                foundSourcePaths = foundSourcePaths,
                scannedTreeUris = scannedTreeUris,
                scannedSourceFolders = scannedTreeUris.isNotEmpty(),
                resolvedPathCache = resolvedPathCache
            )

            cleanupEmptyFolders()

            val refreshed = checkAndRefreshAllBooks(skipBookIds = syncedBookIds)
            if (totalImported > 0 || refreshed > 0) {
                deduplicateAndMergeBooks()
            }

            ensureCoversExtracted()
            scanProgress.value = null
            Result.success(totalImported)
        } catch (e: Exception) {
            scanProgress.value = null
            Result.failure(e)
        } finally {
            _isScanning.value = false
            scanMutex.unlock()
        }
    }

    private suspend fun scanDirectoryRecursively(
        dir: DocumentFile,
        dbParentFolderId: String?,
        foundSourceUris: MutableSet<String>,
        foundSourcePaths: MutableSet<String>,
        foundFolderIds: MutableSet<String>,
        syncedBookIds: MutableSet<String>,
        allExistingBooks: MutableList<Book>,
        allFoldersCache: MutableList<Folder>,
        resolvedPathCache: MutableMap<String, String?>,
        visitedUris: MutableSet<String> = mutableSetOf(),
        depth: Int = 0,
        onProgress: suspend (DocumentFile) -> Unit
    ): Int {
        if (depth > 20 || !visitedUris.add(dir.uri.toString())) {
            return 0
        }
        onProgress(dir)
        val files = dir.listFiles()
        var importedCount = 0

        for (file in files) {
            if (file.isDirectory) {
                val folderName = file.name ?: continue
                var dbFolder = allFoldersCache.find {
                    it.name == folderName && it.parentFolderId == dbParentFolderId
                }

                if (dbFolder == null) {
                    val newId = UUID.randomUUID().toString()
                    val folder = Folder(id = newId, name = folderName, parentFolderId = dbParentFolderId)
                    folderDao.insert(folder)
                    allFoldersCache.add(folder)
                    dbFolder = folder
                }

                foundFolderIds.add(dbFolder.id)
                importedCount += scanDirectoryRecursively(
                    dir = file,
                    dbParentFolderId = dbFolder.id,
                    foundSourceUris = foundSourceUris,
                    foundSourcePaths = foundSourcePaths,
                    foundFolderIds = foundFolderIds,
                    syncedBookIds = syncedBookIds,
                    allExistingBooks = allExistingBooks,
                    allFoldersCache = allFoldersCache,
                    resolvedPathCache = resolvedPathCache,
                    visitedUris = visitedUris,
                    depth = depth + 1,
                    onProgress = onProgress
                )
            } else if (file.isFile) {
                val name = file.name?.lowercase() ?: continue
                if (name.endsWith(".epub") || name.endsWith(".cbz")) {
                    val sourceUriStr = file.uri.toString()
                    val resolvedFile = resolvePathFromUri(file.uri)
                    val resolvedPath = resolvedFile?.absolutePath
                    resolvedPathCache[sourceUriStr] = resolvedPath

                    // ユーザーが本棚から削除済みのファイルはスキャン時に再取り込みしない（外部ファイル自体は消さない）
                    if (isIgnored(sourceUriStr, resolvedPath)) {
                        continue
                    }

                    foundSourceUris.add(sourceUriStr)
                    resolvedPath?.let { foundSourcePaths.add(it) }

                    val existingBook = findExistingBookInternal(
                        sourceUriStr = sourceUriStr,
                        resolvedPath = resolvedPath,
                        title = null,
                        author = null,
                        fileName = file.name ?: "",
                        allBooks = allExistingBooks,
                        resolvedPathCache = resolvedPathCache
                    )

                    if (existingBook != null) {
                        val bookWithUri = if (existingBook.sourceUri != sourceUriStr) {
                            val updated = existingBook.copy(sourceUri = sourceUriStr)
                            bookDao.insert(updated)
                            allExistingBooks.removeIf { it.id == existingBook.id }
                            allExistingBooks.add(updated)
                            updated
                        } else {
                            existingBook
                        }
                        syncedBookIds.add(bookWithUri.id)
                        val updated = syncBookFromSource(bookWithUri, file, dbParentFolderId)
                        if (updated != null) {
                            allExistingBooks.removeIf { it.id == updated.id }
                            allExistingBooks.add(updated)
                            importedCount++
                        }
                    } else {
                        val result = importBook(
                            uri = file.uri,
                            folderId = dbParentFolderId,
                            sourceUri = sourceUriStr,
                            cachedBooks = allExistingBooks,
                            resolvedPathCache = resolvedPathCache
                        )
                        if (result.isSuccess) {
                            bookDao.getBookBySourceUri(sourceUriStr)?.let { syncedBookIds.add(it.id) }
                            importedCount++
                        }
                    }
                }
            }
        }
        return importedCount
    }

    /**
     * 指定された書籍の元ファイルを調べ、更新があれば内部ストレージを上書きして再パース・同期する。
     */
    suspend fun syncBookFromSource(
        book: Book,
        sourceDoc: DocumentFile? = null,
        targetFolderId: String? = book.folderId
    ): Book? = withContext(Dispatchers.IO) {
        try {
            val doc = sourceDoc ?: book.sourceUri?.let {
                try {
                    DocumentFile.fromSingleUri(context, Uri.parse(it))
                } catch (_: Exception) {
                    null
                }
            }

            val destFile = File(book.filePath)
            val internalFileExists = destFile.exists()

            if (!internalFileExists) {
                if (doc != null && doc.exists()) {
                    destFile.parentFile?.mkdirs()
                    context.contentResolver.openInputStream(doc.uri)?.use { input ->
                        FileOutputStream(destFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                } else {
                    return@withContext null
                }
            }

            var isContentModified = false
            var externalSize = 0L

            if (doc != null && doc.exists()) {
                externalSize = doc.length()
                val externalModified = doc.lastModified()
                val internalSize = destFile.length()
                val internalModified = destFile.lastModified()

                isContentModified = (externalSize > 0 && externalSize != book.fileSize) ||
                    (externalSize > 0 && externalSize != internalSize) ||
                    (externalModified > 0 && internalModified > 0 && externalModified > internalModified) ||
                    internalSize == 0L
            }

            if (isContentModified && doc != null) {
                Log.d("BookRepository", "syncBookFromSource: Detected modification for ${book.title} (extSize=$externalSize, bookSize=${book.fileSize})")
                context.contentResolver.openInputStream(doc.uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                }

                var updatedTitle = book.title
                var updatedAuthor = book.author
                var updatedTotalChapters = book.totalChapters
                var updatedCoverPath = book.coverImagePath
                var updatedSeriesTitle = book.seriesTitle
                var updatedSeriesNumber = book.seriesNumber
                var updatedPublisher = book.publisher
                var updatedDescription = book.description

                when (book.formatType) {
                    BookFormat.EPUB -> {
                        val info = EpubParser.parse(destFile.absolutePath, context, book.id)
                        if (info.title.isNotBlank() && info.title != "Unknown Title") {
                            updatedTitle = info.title
                        }
                        if (info.author.isNotBlank() && info.author != "Unknown Author") {
                            updatedAuthor = info.author
                        }
                        updatedTotalChapters = info.chapters.size
                        updatedCoverPath = info.coverImagePath ?: book.coverImagePath
                        updatedSeriesTitle = info.seriesTitle ?: book.seriesTitle
                        updatedSeriesNumber = info.seriesNumber ?: book.seriesNumber
                        updatedPublisher = info.publisher ?: book.publisher
                        updatedDescription = info.description ?: book.description
                    }
                    BookFormat.CBZ -> {
                        val info = CbzParser.parse(context, book.id, destFile.absolutePath, book.title)
                        if (info.title.isNotBlank()) {
                            updatedTitle = info.title
                        }
                        if (!info.author.isNullOrBlank()) {
                            updatedAuthor = info.author
                        }
                        updatedTotalChapters = info.imagePaths.size
                        updatedCoverPath = info.coverImagePath ?: book.coverImagePath
                        updatedSeriesTitle = info.seriesTitle ?: book.seriesTitle
                        updatedSeriesNumber = info.seriesNumber ?: book.seriesNumber
                        updatedPublisher = info.publisher ?: book.publisher
                        updatedDescription = info.description ?: book.description
                        CbzParser.clearCache(context, book.id)
                    }
                }

                val updatedReadStatus = if (book.readStatus == ReadStatus.COMPLETED && updatedTotalChapters > book.totalChapters) {
                    ReadStatus.READING
                } else {
                    book.readStatus
                }

                val updatedBook = book.copy(
                    folderId = targetFolderId,
                    title = updatedTitle,
                    author = updatedAuthor,
                    totalChapters = updatedTotalChapters,
                    fileSize = if (externalSize > 0) externalSize else destFile.length(),
                    coverImagePath = updatedCoverPath,
                    seriesTitle = updatedSeriesTitle,
                    seriesNumber = updatedSeriesNumber,
                    publisher = updatedPublisher,
                    description = updatedDescription,
                    readStatus = updatedReadStatus
                )
                bookDao.insert(updatedBook)
                noCoverBookIds.remove(book.id)
                return@withContext updatedBook
            } else {
                val originalTitle = doc?.name?.let { File(it).nameWithoutExtension }
                val isUuidTitle = book.title.length == 36 && book.title.contains("-")
                val needsChapterFix = book.totalChapters <= 0 && destFile.exists()

                if (book.folderId != targetFolderId || (isUuidTitle && originalTitle != null) || needsChapterFix) {
                    var newTotal = book.totalChapters
                    if (needsChapterFix) {
                        try {
                            when (book.formatType) {
                                BookFormat.EPUB -> newTotal = EpubParser.parse(destFile.absolutePath).chapters.size
                                BookFormat.CBZ -> newTotal = CbzParser.parse(context, book.id, destFile.absolutePath).imagePaths.size
                            }
                        } catch (_: Exception) {}
                    }
                    val updatedBook = book.copy(
                        folderId = targetFolderId,
                        title = if (isUuidTitle && originalTitle != null) originalTitle else book.title,
                        totalChapters = if (needsChapterFix && newTotal > 0) newTotal else book.totalChapters,
                        fileSize = if (book.fileSize == 0L && destFile.exists()) destFile.length() else book.fileSize
                    )
                    bookDao.insert(updatedBook)
                    return@withContext updatedBook
                }
                return@withContext null
            }
        } catch (e: Exception) {
            Log.e("BookRepository", "Error in syncBookFromSource for ${book.id}: ${e.message}", e)
            null
        }
    }

    suspend fun cleanupMissingBooks(
        foundSourceUris: Set<String> = emptySet(),
        foundSourcePaths: Set<String> = emptySet(),
        scannedTreeUris: Set<String> = emptySet(),
        scannedSourceFolders: Boolean = false,
        resolvedPathCache: MutableMap<String, String?> = mutableMapOf()
    ) = withContext(Dispatchers.IO) {
        try {
            val allBooks = bookDao.getAllBooksDirect()
            val treeRootInfo = scannedTreeUris.map { treeUriStr ->
                val treeUri = Uri.parse(treeUriStr)
                val rootId = treeUri.lastPathSegment?.takeIf { it.isNotEmpty() }
                val treeDirPath = resolvePathFromUri(treeUri)?.absolutePath?.let { p ->
                    if (p.endsWith(File.separator)) p else "$p${File.separator}"
                }
                Triple(treeUriStr, rootId, treeDirPath)
            }

            for (book in allBooks) {
                var shouldDelete = false

                val internalFile = File(book.filePath)
                if (!internalFile.exists() || internalFile.length() == 0L) {
                    shouldDelete = true
                }

                if (!shouldDelete && book.sourceUri != null) {
                    val uri = Uri.parse(book.sourceUri)
                    val resolvedPath = resolvedPathCache.getOrPut(book.sourceUri) {
                        resolvePathFromUri(uri)?.absolutePath
                    }
                    val inFoundUris = foundSourceUris.contains(book.sourceUri)
                    val inFoundPaths = resolvedPath != null && foundSourcePaths.contains(resolvedPath)

                    if (scannedSourceFolders) {
                        if (inFoundUris || inFoundPaths) {
                            // 今回のスキャンで実体を確認済みのため openInputStream は不要
                        } else {
                            val isFromScannedFolder = treeRootInfo.any { (treeUriStr, rootId, treeDirPath) ->
                                val decodedSource = Uri.decode(book.sourceUri)
                                val decodedRootId = rootId?.let { Uri.decode(it) }
                                book.sourceUri.startsWith("$treeUriStr/") ||
                                    book.sourceUri == treeUriStr ||
                                    (!decodedRootId.isNullOrEmpty() && (
                                        decodedSource.contains("/document/$decodedRootId/") ||
                                            decodedSource.contains("/tree/$decodedRootId/") ||
                                            decodedSource.endsWith("/$decodedRootId")
                                        )) ||
                                    (resolvedPath != null && treeDirPath != null && resolvedPath.startsWith(treeDirPath))
                            }

                            if (isFromScannedFolder) {
                                shouldDelete = true
                            } else {
                                if (!checkSourceExists(uri, resolvedPath)) {
                                    shouldDelete = true
                                }
                            }
                        }
                    } else {
                        if (!checkSourceExists(uri, resolvedPath)) {
                            shouldDelete = true
                        }
                    }
                }

                if (shouldDelete) {
                    Log.d("BookRepository", "cleanupMissingBooks: Removing ghost book id=${book.id} (${book.title})")
                    deleteBookInternal(book, deleteSourceFile = false, markIgnored = false)
                }
            }
        } catch (e: Exception) {
            Log.e("BookRepository", "cleanupMissingBooks error: ${e.message}", e)
        }
    }

    private fun checkSourceExists(uri: Uri, resolvedPath: String?): Boolean {
        if (resolvedPath != null && File(resolvedPath).exists()) return true
        return try {
            context.contentResolver.openInputStream(uri)?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    suspend fun cleanupDuplicatesAndMissingBooks(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val mergedDuplicates = deduplicateAndMergeBooks()
        val beforeCount = bookDao.getAllBooksDirect().size
        cleanupMissingBooks(scannedSourceFolders = false)
        val afterCount = bookDao.getAllBooksDirect().size
        val cleanedMissing = (beforeCount - afterCount).coerceAtLeast(0)
        Pair(mergedDuplicates, cleanedMissing)
    }

    suspend fun cleanupEmptyFolders() = withContext(Dispatchers.IO) {
        try {
            val currentFolders = folderDao.getAllFoldersDirect().toMutableList()
            val bookFolderIds = bookDao.getAllBooksDirect().mapNotNull { it.folderId }.toSet()

            var changed = true
            while (changed) {
                changed = false
                val parentIdsWithChildren = currentFolders.mapNotNull { it.parentFolderId }.toSet()
                val emptyFolders = currentFolders.filter { folder ->
                    folder.id !in bookFolderIds && folder.id !in parentIdsWithChildren
                }
                if (emptyFolders.isNotEmpty()) {
                    for (folder in emptyFolders) {
                        folderDao.delete(folder)
                        currentFolders.remove(folder)
                    }
                    changed = true
                }
            }
        } catch (e: Exception) {
            Log.e("BookRepository", "cleanupEmptyFolders error: ${e.message}", e)
        }
    }

    suspend fun updateProgress(
        bookId: String,
        currentChapterIndex: Int,
        scrollPosition: Float,
        status: ReadStatus
    ) = withContext(Dispatchers.IO) {
        val book = bookDao.getBookById(bookId) ?: return@withContext
        val finishedAt = if (status == ReadStatus.COMPLETED && book.readStatus != ReadStatus.COMPLETED) {
            System.currentTimeMillis()
        } else {
            book.finishedAt
        }

        val json = try {
            JSONObject(book.chapterProgressJson)
        } catch (_: Exception) {
            JSONObject()
        }
        json.put(currentChapterIndex.toString(), scrollPosition.toDouble())

        val updated = book.copy(
            currentChapterIndex = currentChapterIndex,
            scrollPosition = scrollPosition,
            readStatus = status,
            lastReadAt = System.currentTimeMillis(),
            finishedAt = finishedAt,
            chapterProgressJson = json.toString()
        )
        bookDao.insert(updated)

        val currentLastId = getAppSettingsDirect()?.lastReadBookId
        if (currentLastId != bookId) {
            mutateAppSettings { it.copy(lastReadBookId = bookId) }
        }
        TumugiWidgetProvider.triggerUpdate(context)
    }

    /**
     * 本棚から書籍を削除する。外部ストレージ上の元ファイルは保護のため削除せず、
     * 無視リストへ登録して次回スキャンでの再取り込みのみ防止する。
     */
    suspend fun deleteBook(book: Book) = withContext(Dispatchers.IO) {
        deleteBookInternal(book, deleteSourceFile = false, markIgnored = true)
    }

    private suspend fun deleteBookInternal(
        book: Book,
        deleteSourceFile: Boolean,
        markIgnored: Boolean
    ) {
        val file = File(book.filePath)
        if (file.exists()) {
            file.delete()
        }
        if (book.formatType == BookFormat.CBZ) {
            CbzParser.clearCache(context, book.id)
        }
        book.coverImagePath?.let { cPath ->
            File(cPath).takeIf { it.exists() }?.delete()
        }

        if (book.sourceUri != null) {
            val uri = Uri.parse(book.sourceUri)
            val resolvedFile = resolvePathFromUri(uri)
            val resolvedPath = resolvedFile?.absolutePath
            if (markIgnored) {
                addIgnoredSourceUri(book.sourceUri, resolvedPath ?: "")
            }

            if (deleteSourceFile) {
                try {
                    var deleted = false
                    if (resolvedFile != null && resolvedFile.exists()) {
                        deleted = runCatching { resolvedFile.delete() }.getOrDefault(false)
                    }
                    if (!deleted) {
                        deleted = runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
                    }
                    if (!deleted) {
                        runCatching {
                            val doc = DocumentFile.fromSingleUri(context, uri)
                            if (doc != null && doc.exists()) doc.delete()
                        }
                    }
                } catch (e: Exception) {
                    Log.e("BookRepository", "Failed to delete source file for book ${book.id}: ${e.message}")
                }
            }
        }

        bookDao.deleteBookmarksForBook(book.id)
        bookDao.delete(book)

        val currentLastId = getAppSettingsDirect()?.lastReadBookId
        if (currentLastId == book.id) {
            mutateAppSettings { it.copy(lastReadBookId = null) }
            TumugiWidgetProvider.triggerUpdate(context)
        }
    }

    suspend fun ensureCoversExtracted() = withContext(Dispatchers.IO) {
        try {
            val books = bookDao.getAllBooksDirect()
            for (book in books) {
                val hasValidCover = !book.coverImagePath.isNullOrBlank() && File(book.coverImagePath).exists()
                if (hasValidCover || book.id in noCoverBookIds) continue

                val path = when (book.formatType) {
                    BookFormat.CBZ -> CbzParser.extractCover(context, book.id, book.filePath)
                    BookFormat.EPUB -> EpubParser.parse(book.filePath, context, book.id).coverImagePath
                }
                if (path != null) {
                    bookDao.insert(book.copy(coverImagePath = path))
                } else {
                    noCoverBookIds.add(book.id)
                }
            }
        } catch (e: Exception) {
            Log.e("BookRepository", "ensureCoversExtracted error: ${e.message}", e)
        }
    }

    /**
     * すべての登録済み書籍を点検し、ファイルサイズ変更や未取得の話数を再同期する。
     */
    suspend fun checkAndRefreshAllBooks(skipBookIds: Set<String> = emptySet()): Int = withContext(Dispatchers.IO) {
        var updatedCount = 0
        try {
            val books = bookDao.getAllBooksDirect()
            for (book in books) {
                if (book.id in skipBookIds) continue

                if (book.sourceUri != null) {
                    val synced = syncBookFromSource(book)
                    if (synced != null) {
                        updatedCount++
                        continue
                    }
                }

                val file = File(book.filePath)
                if (!file.exists()) continue

                var needsUpdate = false
                var updatedTotalChapters = book.totalChapters
                var updatedFileSize = book.fileSize
                val actualFileSize = file.length()

                if (actualFileSize > 0 && actualFileSize != book.fileSize) {
                    needsUpdate = true
                    updatedFileSize = actualFileSize
                }

                if (needsUpdate || book.totalChapters <= 0) {
                    try {
                        when (book.formatType) {
                            BookFormat.EPUB -> {
                                val info = EpubParser.parse(book.filePath, context, book.id)
                                if (info.chapters.isNotEmpty() && info.chapters.size != book.totalChapters) {
                                    updatedTotalChapters = info.chapters.size
                                    needsUpdate = true
                                }
                            }
                            BookFormat.CBZ -> {
                                val info = CbzParser.parse(context, book.id, book.filePath, book.title)
                                if (info.imagePaths.isNotEmpty() && info.imagePaths.size != book.totalChapters) {
                                    updatedTotalChapters = info.imagePaths.size
                                    needsUpdate = true
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("BookRepository", "Failed to check book ${book.id}: ${e.message}")
                    }
                }

                if (needsUpdate) {
                    val updatedReadStatus = if (book.readStatus == ReadStatus.COMPLETED && updatedTotalChapters > book.totalChapters) {
                        ReadStatus.READING
                    } else {
                        book.readStatus
                    }
                    bookDao.insert(
                        book.copy(
                            totalChapters = updatedTotalChapters,
                            fileSize = updatedFileSize,
                            readStatus = updatedReadStatus
                        )
                    )
                    updatedCount++
                }
            }
        } catch (e: Exception) {
            Log.e("BookRepository", "Error during checkAndRefreshAllBooks: ${e.message}", e)
        }
        updatedCount
    }

    /**
     * 一時キャッシュディレクトリ（books / cbz_temp / カスタムフォント一時ファイル / 孤立カバー）を削除する。
     */
    suspend fun clearAllCaches() = withContext(Dispatchers.IO) {
        CbzParser.clearAllCaches(context)
        context.cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("active_reader_font_") || file.name.startsWith("active_reader_bg_")) {
                file.delete()
            }
        }
        cleanupOrphanedCache()
    }

    suspend fun reScanFromScratch(): Result<Int> = withContext(Dispatchers.IO) {
        try {
            clearIgnoredSourceUris()
            noCoverBookIds.clear()
            val books = bookDao.getAllBooksDirect()
            for (book in books) {
                File(book.filePath).takeIf { it.exists() }?.delete()
                if (book.formatType == BookFormat.CBZ) {
                    CbzParser.clearCache(context, book.id)
                }
            }
            bookDao.deleteAllBookmarks()
            bookDao.deleteAllBooks()
            folderDao.deleteAllFolders()
            clearAllCaches()
            scanFolders()
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun getFileName(context: Context, uri: Uri): String? {
        var name: String? = null
        if (uri.scheme == "content") {
            try {
                val doc = DocumentFile.fromSingleUri(context, uri)
                if (doc != null && doc.name != null) {
                    name = doc.name
                }
            } catch (_: Exception) {}
            if (name == null) {
                context.contentResolver.query(uri, null, null, null, null)?.use {
                    if (it.moveToFirst()) {
                        val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index != -1) {
                            name = it.getString(index)
                        }
                    }
                }
            }
        }
        if (name == null) {
            name = uri.path
            val cut = name?.lastIndexOf('/')
            if (cut != null && cut != -1) {
                name = name?.substring(cut + 1)
            }
        }
        val currentName = name
        if (currentName != null && currentName.length == 36 && currentName.contains("-")) {
            try {
                val decodedStr = Uri.decode(uri.toString())
                val lastSegment = decodedStr.substringAfterLast('/')
                if (lastSegment.contains('.') && !lastSegment.contains('%')) {
                    name = lastSegment
                }
            } catch (_: Exception) {}
        }
        return name
    }

    suspend fun updateBook(book: Book) = withContext(Dispatchers.IO) {
        bookDao.insert(book)
    }

    fun getBookmarks(bookId: String): Flow<List<Bookmark>> = bookDao.getBookmarksForBook(bookId)
    suspend fun insertBookmark(bookmark: Bookmark) = withContext(Dispatchers.IO) {
        bookDao.insertBookmark(bookmark)
    }
    suspend fun deleteBookmark(bookmark: Bookmark) = withContext(Dispatchers.IO) {
        bookDao.deleteBookmark(bookmark)
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val settings = getAppSettingsDirect() ?: AppSettings()
        val folders = folderDao.getAllFoldersDirect()
        val books = bookDao.getAllBooksDirect()
        val bookmarks = bookDao.getAllBookmarksDirect()
        val backupData = BackupData(
            version = 21,
            exportedAt = System.currentTimeMillis(),
            appSettings = settings,
            folders = folders,
            books = books,
            bookmarks = bookmarks
        )
        gson.toJson(backupData)
    }

    /**
     * JSONバックアップをDBトランザクション内で安全に復元する。
     * 【設計意図】
     * 別端末や再インストール後の復元時に、端末ローカルに存在する有効な filePath / coverImagePath を
     * バックアップ内の古いパスで上書きして書籍が消失する事故を防ぐため、
     * 既存書籍については読書進捗・メタデータのみをマージします。
     */
    @Suppress("USELESS_ELVIS", "SENSELESS_COMPARISON")
    suspend fun importBackupJson(json: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val backup = gson.fromJson(json, BackupData::class.java) ?: return@withContext false

            database.withTransaction {
                backup.appSettings?.let { rawSettings ->
                    val defaults = AppSettings()
                    val safeSettings = rawSettings.copy(
                        id = 1,
                        epubBackgroundColor = rawSettings.epubBackgroundColor ?: defaults.epubBackgroundColor,
                        epubTextColor = rawSettings.epubTextColor ?: defaults.epubTextColor,
                        epubCustomCss = rawSettings.epubCustomCss ?: defaults.epubCustomCss,
                        bookSourceFolderUris = rawSettings.bookSourceFolderUris ?: defaults.bookSourceFolderUris,
                        bookshelfStatusFilter = rawSettings.bookshelfStatusFilter ?: defaults.bookshelfStatusFilter,
                        bookshelfTagFilter = rawSettings.bookshelfTagFilter ?: defaults.bookshelfTagFilter,
                        bookshelfViewTypeEpub = rawSettings.bookshelfViewTypeEpub ?: defaults.bookshelfViewTypeEpub,
                        bookshelfViewTypeCbz = rawSettings.bookshelfViewTypeCbz ?: defaults.bookshelfViewTypeCbz,
                        bookshelfViewTypeAll = rawSettings.bookshelfViewTypeAll ?: defaults.bookshelfViewTypeAll,
                        uiAccentColor = rawSettings.uiAccentColor ?: defaults.uiAccentColor,
                        statsLastActiveDay = rawSettings.statsLastActiveDay ?: defaults.statsLastActiveDay,
                        quickMenuTiles = rawSettings.quickMenuTiles ?: defaults.quickMenuTiles,
                        startupScreen = rawSettings.startupScreen ?: defaults.startupScreen,
                        statsReadingTimeHistoryJson = rawSettings.statsReadingTimeHistoryJson ?: defaults.statsReadingTimeHistoryJson,
                        navTapScrollAmount = rawSettings.navTapScrollAmount ?: defaults.navTapScrollAmount,
                        navVolumeScrollAmount = rawSettings.navVolumeScrollAmount ?: defaults.navVolumeScrollAmount
                    )
                    appSettingsDao.insert(safeSettings)
                }

                backup.folders.orEmpty().forEach { f ->
                    if (!f.id.isNullOrBlank() && !f.name.isNullOrBlank()) {
                        folderDao.insert(f)
                    }
                }

                val existing = bookDao.getAllBooksDirect().associateBy { it.id }
                backup.books.orEmpty().forEach { b ->
                    if (b.id.isNullOrBlank() || b.title.isNullOrBlank()) return@forEach
                    val safeChapterJson = b.chapterProgressJson ?: "{}"
                    val safeTags = b.tags ?: ""
                    val cur = existing[b.id]
                    if (cur != null) {
                        val merged = cur.copy(
                            currentChapterIndex = b.currentChapterIndex,
                            scrollPosition = b.scrollPosition,
                            readStatus = b.readStatus,
                            lastReadAt = maxOf(cur.lastReadAt, b.lastReadAt),
                            finishedAt = b.finishedAt ?: cur.finishedAt,
                            chapterProgressJson = safeChapterJson,
                            isFavorite = b.isFavorite || cur.isFavorite,
                            tags = if (safeTags.isNotBlank()) safeTags else cur.tags,
                            encoding = b.encoding ?: cur.encoding,
                            directionOverride = b.directionOverride ?: cur.directionOverride,
                            seriesTitle = b.seriesTitle ?: cur.seriesTitle,
                            seriesNumber = b.seriesNumber ?: cur.seriesNumber,
                            publisher = b.publisher ?: cur.publisher,
                            description = b.description ?: cur.description
                        )
                        bookDao.update(merged)
                    } else if (!b.filePath.isNullOrBlank() && File(b.filePath).exists()) {
                        bookDao.insert(
                            b.copy(
                                author = b.author ?: "Unknown",
                                tags = safeTags,
                                chapterProgressJson = safeChapterJson
                            )
                        )
                    }
                }

                backup.bookmarks.orEmpty().forEach { bm ->
                    if (!bm.id.isNullOrBlank() && !bm.bookId.isNullOrBlank()) {
                        bookDao.insertBookmark(
                            bm.copy(
                                selectedText = bm.selectedText ?: "",
                                note = bm.note ?: "",
                                colorHex = bm.colorHex ?: "#FFEB3B"
                            )
                        )
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e("BookRepository", "importBackupJson error: ${e.message}", e)
            false
        }
    }

    /**
     * ライブラリから削除された書籍の孤立カバー画像ファイルや、
     * CBZ展開時の一時キャッシュファイルを検索して物理削除する。
     */
    suspend fun cleanupOrphanedCache(): Int = withContext(Dispatchers.IO) {
        var deletedCount = 0
        val allBooks = bookDao.getAllBooksDirect()
        val activeCoverPaths = allBooks.mapNotNull { it.coverImagePath }.toSet()

        val coversDir = File(context.filesDir, "covers")
        if (coversDir.exists() && coversDir.isDirectory) {
            coversDir.listFiles()?.forEach { file ->
                if (!activeCoverPaths.contains(file.absolutePath)) {
                    if (file.delete()) deletedCount++
                }
            }
        }

        val cbzTempDir = File(context.cacheDir, "cbz_temp")
        if (cbzTempDir.exists() && cbzTempDir.isDirectory) {
            cbzTempDir.listFiles()?.forEach { file ->
                if (file.delete()) deletedCount++
            }
        }

        deletedCount
    }

    /**
     * 読書時間（秒）および読書文字数を集計し、本日・昨日・累計・過去365日履歴JSONに安全に加算・保存する。
     * 【設計意図】
     * settingsMutex で直列化し、1日あたり最大24時間(86400秒)のクランプ差分のみを累計へ加算することで
     * 並行更新によるロストアップデートと異常値混入を防ぎます。
     */
    suspend fun incrementReadingStats(seconds: Long, charactersCount: Long = 0L) = withContext(Dispatchers.IO) {
        if (seconds <= 0L && charactersCount <= 0L) return@withContext
        val safeSeconds = seconds.coerceAtLeast(0L)
        val safeChars = charactersCount.coerceAtLeast(0L)

        mutateAppSettings { settings ->
            val today = LocalDate.now()
            val todayStr = today.toString()
            val yesterdayStr = today.minusDays(1).toString()

            val historyJson = try {
                JSONObject(settings.statsReadingTimeHistoryJson)
            } catch (_: Exception) {
                JSONObject()
            }

            val currentTodayVal = historyJson.optLong(todayStr, 0L).coerceIn(0L, 86400L)
            val newTodaySeconds = (currentTodayVal + safeSeconds).coerceAtMost(86400L)
            val clampedDelta = (newTodaySeconds - currentTodayVal).coerceAtLeast(0L)
            historyJson.put(todayStr, newTodaySeconds)

            val rawYesterday = historyJson.optLong(yesterdayStr, 0L)
            val yesterdaySeconds = rawYesterday.coerceIn(0L, 86400L)
            if (rawYesterday > 86400L) {
                historyJson.put(yesterdayStr, yesterdaySeconds)
            }

            if (historyJson.length() > 365) {
                val keys = mutableListOf<String>()
                val keyIterator = historyJson.keys()
                while (keyIterator.hasNext()) {
                    keys.add(keyIterator.next())
                }
                keys.sorted().take(keys.size - 365).forEach { keyToRemove ->
                    historyJson.remove(keyToRemove)
                }
            }

            settings.copy(
                statsReadingTimeToday = newTodaySeconds,
                statsReadingTimeYesterday = yesterdaySeconds,
                statsReadingTimeCumulative = settings.statsReadingTimeCumulative + clampedDelta,
                statsLastActiveDay = todayStr,
                statsReadCharacters = settings.statsReadCharacters + safeChars,
                statsReadingTimeHistoryJson = historyJson.toString()
            )
        }
        ReadingTimeWidgetProvider.triggerUpdate(context)
    }
}
