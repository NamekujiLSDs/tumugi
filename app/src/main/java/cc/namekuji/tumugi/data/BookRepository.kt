package cc.namekuji.tumugi.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import cc.namekuji.tumugi.model.CbzParser
import cc.namekuji.tumugi.model.EpubParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class BookRepository(
    private val context: Context,
    private val bookDao: BookDao,
    private val folderDao: FolderDao,
    private val appSettingsDao: AppSettingsDao
) {
    init {
        createDefaultFolders()
    }

    private fun createDefaultFolders() {
        try {
            val documentsDir = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOCUMENTS
            )
            val tumugiDir = File(documentsDir, "tumugi")
            val mangaDir = File(tumugiDir, "manga")
            val novelDir = File(tumugiDir, "novel")

            if (!mangaDir.exists()) mangaDir.mkdirs()
            if (!novelDir.exists()) novelDir.mkdirs()
        } catch (e: Exception) {
            android.util.Log.e("BookRepository", "Failed to create default folders: ${e.message}")
        }
    }
    val allFolders: Flow<List<Folder>> = folderDao.getAllFolders()
    val rootFolders: Flow<List<Folder>> = folderDao.getRootFolders()
    fun getFoldersInFolder(parentId: String): Flow<List<Folder>> = folderDao.getFoldersInFolder(parentId)

    val allBooks: Flow<List<Book>> = bookDao.getAllBooks()
    val rootBooks: Flow<List<Book>> = bookDao.getRootBooks()
    fun getBooksInFolder(folderId: String): Flow<List<Book>> = bookDao.getBooksInFolder(folderId)
    fun getBookByIdFlow(id: String): Flow<Book?> = bookDao.getBookByIdFlow(id)
    suspend fun getBookById(id: String): Book? = bookDao.getBookById(id)

    val appSettings: Flow<AppSettings?> = appSettingsDao.getSettings()
    suspend fun getAppSettingsDirect(): AppSettings? = appSettingsDao.getSettingsDirect()
    suspend fun updateAppSettings(settings: AppSettings) = appSettingsDao.insert(settings)

    suspend fun createFolder(name: String, parentId: String?) = withContext(Dispatchers.IO) {
        val folder = Folder(id = UUID.randomUUID().toString(), name = name, parentFolderId = parentId)
        folderDao.insert(folder)
    }

    suspend fun deleteFolder(folder: Folder) = withContext(Dispatchers.IO) {
        val booksInFolder = bookDao.getAllBooksDirect().filter { it.folderId == folder.id }
        for (b in booksInFolder) {
            deleteBook(b)
        }
        bookDao.deleteBooksInFolder(folder.id)
        folderDao.delete(folder)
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

    /**
     * URIから書籍ファイルを内部ストレージにインポートし、DBに登録する。
     * 【設計意図】
     * 過去にインポート済みの同一書籍（同一sourceUri、同一物理パス、同一タイトル＋著者）が存在する場合に
     * 新規UUIDで多重登録されて本棚に同じ本が複数並ぶのを防ぐため、事前に既存レコードを多段階照合します。
     * 既存書籍が存在する場合は、読書履歴や進捗を保持したまま最新ファイル実体・メタデータ（総話数等）を上書き更新します。
     */
    suspend fun importBook(uri: Uri, folderId: String?, sourceUri: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val fileName = getFileName(context, uri) ?: "Unknown_${System.currentTimeMillis()}"
            val ext = File(fileName).extension.lowercase()
            val format = when (ext) {
                "epub" -> BookFormat.EPUB
                "cbz" -> BookFormat.CBZ
                else -> return@withContext Result.failure(IllegalArgumentException("Unsupported file format: $ext"))
            }

            val bookId = UUID.randomUUID().toString()
            val destFile = File(context.filesDir, "books/$bookId.$ext")
            destFile.parentFile?.mkdirs()

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext Result.failure(Exception("Failed to open URI stream"))

            val filePath = destFile.absolutePath

            var title = File(fileName).nameWithoutExtension
            var author = "Unknown"
            var totalChapters = 0
            var coverPath: String? = null
            var seriesTitle: String? = null
            var seriesNumber: Float? = null
            var publisher: String? = null
            var description: String? = null
            val fileSize = destFile.length()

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

            // 既存の同一書籍が存在するか多段階照合でチェック（重複登録ガード）
            val resolvedFile = resolvePathFromUri(uri)
            val resolvedPath = resolvedFile?.absolutePath
            val allExisting = bookDao.getAllBooksDirect()
            val existing = findExistingBookInternal(
                sourceUriStr = sourceUri ?: uri.toString(),
                resolvedPath = resolvedPath,
                title = title,
                author = author,
                fileName = fileName,
                allBooks = allExisting
            )

            if (existing != null) {
                android.util.Log.d("BookRepository", "importBook: Duplicate book detected for '${title}'. Updating existing id=${existing.id}")
                // すでに同じ書籍が存在する場合、新規レコードを作らず既存レコードを更新する
                val targetFile = File(existing.filePath)
                if (destFile.absolutePath != targetFile.absolutePath) {
                    if (targetFile.exists()) targetFile.delete()
                    destFile.copyTo(targetFile, overwrite = true)
                    destFile.delete()
                }

                val updatedCover = coverPath ?: existing.coverImagePath
                val updatedReadStatus = if (existing.readStatus == ReadStatus.COMPLETED && totalChapters > existing.totalChapters) {
                    ReadStatus.READING
                } else {
                    existing.readStatus
                }

                val updatedBook = existing.copy(
                    folderId = folderId ?: existing.folderId,
                    title = if (title != "Unknown" && title.isNotBlank()) title else existing.title,
                    author = if (author != "Unknown" && author.isNotBlank()) author else existing.author,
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
                lastReadAt = System.currentTimeMillis(),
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
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 与えられたファイル情報から、ライブラリ内に既に存在する書籍レコードを多段階で特定する。
     * 【設計意図】
     * 1. sourceUri 文字列の一致
     * 2. 外部物理ファイルパス（resolvedPath）の一致
     * 3. 同一タイトル ＋ 同一著者の一致
     * 4. ファイル名（拡張子除く）の一致
     * SAF経由でのURI形式の違いや、手動インポートとフォルダ同期の差異による
     * 同一書籍の重複登録（二重表示）を完全に防止するために多角的な照合を行います。
     */
    fun findExistingBookInternal(
        sourceUriStr: String?,
        resolvedPath: String?,
        title: String?,
        author: String?,
        fileName: String,
        allBooks: List<Book>
    ): Book? {
        // 1. sourceUri の一致
        if (!sourceUriStr.isNullOrBlank()) {
            val byUri = allBooks.firstOrNull { it.sourceUri == sourceUriStr }
            if (byUri != null) return byUri
        }

        // 2. 物理ファイルパスの一致
        if (!resolvedPath.isNullOrBlank()) {
            val byPath = allBooks.firstOrNull { book ->
                book.sourceUri?.let { uriStr ->
                    val resolved = resolvePathFromUri(Uri.parse(uriStr))
                    resolved?.absolutePath == resolvedPath
                } == true
            }
            if (byPath != null) return byPath
        }

        // 3. タイトル ＋ 著者の一致（有効なタイトルが存在する場合）
        if (!title.isNullOrBlank() && title != "Unknown" && title.length >= 2) {
            val normalizedTitle = title.trim().lowercase()
            val normalizedAuthor = author?.trim()?.lowercase() ?: ""
            val byTitleAuthor = allBooks.firstOrNull { book ->
                val bTitle = book.title.trim().lowercase()
                val bAuthor = book.author.trim().lowercase()
                (bTitle == normalizedTitle && (normalizedAuthor.isBlank() || bAuthor.isBlank() || bAuthor == normalizedAuthor)) ||
                (bTitle.length >= 4 && normalizedTitle.length >= 4 && (bTitle.contains(normalizedTitle) || normalizedTitle.contains(bTitle)))
            }
            if (byTitleAuthor != null) return byTitleAuthor
        }

        // 4. ファイル名（拡張子除く）の一致
        val nameWithoutExt = File(fileName).nameWithoutExtension.trim().lowercase()
        if (nameWithoutExt.isNotBlank() && nameWithoutExt != "unknown") {
            val byFileName = allBooks.firstOrNull { book ->
                val bTitle = book.title.trim().lowercase()
                bTitle == nameWithoutExt || (bTitle.length >= 3 && nameWithoutExt.contains(bTitle))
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
                        if (type.equals("primary", ignoreCase = true)) {
                            return File(android.os.Environment.getExternalStorageDirectory(), relativePath)
                        } else {
                            return File("/storage/$type", relativePath)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("BookRepository", "Failed to resolve path from URI $uri: ${e.message}")
        }
        return null
    }

    /**
     * データベース内の書籍データを点検し、同一のタイトル・著者を持つ重複レコードを検出して安全に統合する。
     * 【設計意図】
     * 外部ストレージの再スキャンや手動インポートの重複により、同一の書籍が異なるUUIDで複数登録され、
     * 本棚に同名小説が並んでしまう不具合を解決するための処理です。
     * 重複が検出された場合：
     * 1. 最も読書が進んでいるレコード（lastReadAtが最新、進捗率が高いもの、お気に入り等）を「マスター書籍」として保持します。
     * 2. 重複レコードに紐づくしおり（Bookmark）をマスター書籍に付け替えて保護します。
     * 3. 重複レコードの内部実体ファイル（books/<UUID>.epub）を削除してストレージを解放します。
     * 4. データベースから重複レコードを安全に削除します。
     * @return 統合・削除された重複レコードの件数
     */
    suspend fun deduplicateAndMergeBooks(): Int = withContext(Dispatchers.IO) {
        var mergedCount = 0
        try {
            val allBooks = bookDao.getAllBooksDirect()
            if (allBooks.size <= 1) return@withContext 0

            // タイトルと著者の正規化キーでグループ化
            val grouped = allBooks.groupBy { book ->
                val cleanTitle = book.title.trim().lowercase()
                val cleanAuthor = book.author.trim().lowercase()
                "$cleanTitle:::$cleanAuthor"
            }

            for ((key, group) in grouped) {
                if (group.size <= 1) continue

                android.util.Log.d("BookRepository", "deduplicateAndMergeBooks: Found ${group.size} duplicate books for key: $key")

                // マスター書籍の選定基準:
                // 1. lastReadAt が最新
                // 2. 読書進捗（currentChapterIndex または scrollPosition）が進んでいる
                // 3. お気に入り（isFavorite）
                // 4. sourceUri が有効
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
                    // 1. 重複書籍のしおりをマスターに付け替え
                    val bookmarks = bookDao.getBookmarksForBookDirect(dup.id)
                    for (bm in bookmarks) {
                        bookDao.insertBookmark(bm.copy(id = UUID.randomUUID().toString(), bookId = master.id))
                    }
                    bookDao.deleteBookmarksForBook(dup.id)

                    // 2. もしマスターに sourceUri がなく、重複側に sourceUri があれば引き継ぐ
                    if (updatedMaster.sourceUri.isNullOrBlank() && !dup.sourceUri.isNullOrBlank()) {
                        updatedMaster = updatedMaster.copy(sourceUri = dup.sourceUri)
                    }
                    // お気に入りの引き継ぎ
                    if (!updatedMaster.isFavorite && dup.isFavorite) {
                        updatedMaster = updatedMaster.copy(isFavorite = true)
                    }

                    // 3. 重複書籍の内部実体ファイルを削除（マスターのファイルと異なる場合のみ）
                    if (dup.filePath != master.filePath) {
                        val dupFile = File(dup.filePath)
                        if (dupFile.exists()) {
                            dupFile.delete()
                        }
                    }
                    if (dup.coverImagePath != null && dup.coverImagePath != master.coverImagePath) {
                        val dupCover = File(dup.coverImagePath)
                        if (dupCover.exists()) {
                            dupCover.delete()
                        }
                    }

                    // 4. DBから重複レコードを削除
                    bookDao.delete(dup)
                    mergedCount++
                    android.util.Log.d("BookRepository", "deduplicateAndMergeBooks: Merged and removed duplicate book id=${dup.id} (${dup.title}) into master id=${master.id}")
                }

                // 更新されたマスターを保存
                bookDao.insert(updatedMaster)
            }
        } catch (e: Exception) {
            android.util.Log.e("BookRepository", "deduplicateAndMergeBooks error: ${e.message}", e)
        }
        mergedCount
    }

    private val scanMutex = kotlinx.coroutines.sync.Mutex()
    val scanProgress = MutableStateFlow<String?>(null)

    /**
     * 登録された外部フォルダを再帰スキャンし、書籍・フォルダ階層をローカルDBと同期する。
     * 【設計意図】
     * 複数画面（起動時MainActivity、BookshelfViewModelの初期化、ユーザーの手動更新）から
     * 同時にscanFolders()が呼び出されると、DBトランザクションやファイルI/Oの競合が発生し、
     * 書籍の重複登録やクラッシュの原因となります。Mutex.tryLock() による排他制御を導入し、
     * スキャン実行中の重複起動を安全にスキップします。
     */
    suspend fun scanFolders(): Result<Int> = withContext(Dispatchers.IO) {
        if (!scanMutex.tryLock()) {
            android.util.Log.d("BookRepository", "scanFolders: スキャンが既に進行中のため、今回の並行実行リクエストをスキップしました")
            return@withContext Result.success(0)
        }
        try {
            scanProgress.value = "スキャンを開始しています..."
            // スキャン開始前に既存の重複書籍を点検・統合
            deduplicateAndMergeBooks()

            val settings = getAppSettingsDirect() ?: return@withContext Result.failure(Exception("Settings not loaded"))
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
            var totalImported = 0

            // 既存の書籍一覧をキャッシュして多段階重複チェックに利用
            val allExistingBooks = bookDao.getAllBooksDirect().toMutableList()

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
                } catch (e: Exception) {
                    null
                } ?: continue

                if (!rootDoc.exists()) continue
                scannedTreeUris.add(uriString)

                scanProgress.value = "フォルダ「${rootDoc.name ?: "ルート"}」をスキャン中..."
                val count = scanDirectoryRecursively(rootDoc, null, foundSourceUris, foundSourcePaths, foundFolderIds, allExistingBooks) { currentDir ->
                    scanProgress.value = "フォルダ「${currentDir.name ?: "不明"}」をスキャン中..."
                }
                totalImported += count
            }

            // スキャン対象フォルダ内に存在しなくなった本のクリーンアップ
            cleanupMissingBooks(foundSourceUris, foundSourcePaths, scannedTreeUris, scannedSourceFolders = scannedTreeUris.isNotEmpty())

            // 空になった自動同期フォルダのクリーンアップ
            cleanupEmptyFolders()

            // 内部書籍・直接インポート書籍のサイズ変更・章数自己修復
            checkAndRefreshAllBooks()

            // スキャン完了後の最終重複整理
            deduplicateAndMergeBooks()

            ensureCoversExtracted()
            scanProgress.value = null
            Result.success(totalImported)
        } catch (e: Exception) {
            scanProgress.value = null
            Result.failure(e)
        } finally {
            scanMutex.unlock()
        }
    }

    private suspend fun scanDirectoryRecursively(
        dir: DocumentFile,
        dbParentFolderId: String?,
        foundSourceUris: MutableSet<String>,
        foundSourcePaths: MutableSet<String>,
        foundFolderIds: MutableSet<String>,
        allExistingBooks: MutableList<Book>,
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

        // すべてのフォルダを取得してキャッシュ（クエリ回数を減らすため）
        val existingFolders = folderDao.getAllFoldersDirect()
        
        for (file in files) {
            if (file.isDirectory) {
                val folderName = file.name ?: continue
                // 既存のフォルダを探す（同じ親フォルダ内で同じ名前のもの）
                var dbFolder = existingFolders.find { 
                    it.name == folderName && it.parentFolderId == dbParentFolderId 
                }
                
                if (dbFolder == null) {
                    val newId = UUID.randomUUID().toString()
                    val folder = Folder(id = newId, name = folderName, parentFolderId = dbParentFolderId)
                    folderDao.insert(folder)
                    dbFolder = folder
                }
                
                foundFolderIds.add(dbFolder.id)
                // サブフォルダを再帰スキャン
                importedCount += scanDirectoryRecursively(file, dbFolder.id, foundSourceUris, foundSourcePaths, foundFolderIds, allExistingBooks, visitedUris, depth + 1, onProgress)
            } else if (file.isFile) {
                val name = file.name?.lowercase() ?: continue
                if (name.endsWith(".epub") || name.endsWith(".cbz")) {
                    val sourceUriStr = file.uri.toString()
                    val resolvedFile = resolvePathFromUri(file.uri)
                    val resolvedPath = resolvedFile?.absolutePath

                    // 本棚から削除された履歴のあるファイルは自動スキャンで再取り込みしない
                    if (isIgnored(sourceUriStr, resolvedPath)) {
                        try {
                            resolvedFile?.let { if (it.exists()) it.delete() }
                        } catch (_: Exception) {}
                        continue
                    }

                    foundSourceUris.add(sourceUriStr)
                    resolvedPath?.let { foundSourcePaths.add(it) }

                    // 多段階照合による既存書籍の特定（重複インポート防止）
                    val existingBook = findExistingBookInternal(
                        sourceUriStr = sourceUriStr,
                        resolvedPath = resolvedPath,
                        title = null,
                        author = null,
                        fileName = file.name ?: "",
                        allBooks = allExistingBooks
                    )
                    
                    if (existingBook != null) {
                        // 外部URIが未設定または古い場合は最新化
                        val bookWithUri = if (existingBook.sourceUri != sourceUriStr) {
                            val updated = existingBook.copy(sourceUri = sourceUriStr)
                            bookDao.insert(updated)
                            allExistingBooks.removeIf { it.id == existingBook.id }
                            allExistingBooks.add(updated)
                            updated
                        } else {
                            existingBook
                        }
                        val updated = syncBookFromSource(bookWithUri, file, dbParentFolderId)
                        if (updated != null) {
                            allExistingBooks.removeIf { it.id == updated.id }
                            allExistingBooks.add(updated)
                            importedCount++
                        }
                    } else {
                        // 新規インポート
                        val result = importBook(file.uri, dbParentFolderId, sourceUriStr)
                        if (result.isSuccess) {
                            // キャッシュにも追加
                            bookDao.getBookBySourceUri(sourceUriStr)?.let { allExistingBooks.add(it) }
                            importedCount++
                        }
                    }
                }
            }
        }
        return importedCount
    }


    /**
     * 指定された書籍の元ファイル（sourceUri または渡された DocumentFile）を調べ、
     * ファイルサイズや更新日時の変化、あるいは話数のズレがあれば内部ストレージを上書きして再パース・同期する。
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
                } catch (e: Exception) {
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

                // 更新判定:
                // 1. 外部ファイルサイズが取得可能で、既存レコードの fileSize または内部ファイルのサイズと異なる
                // 2. 外部ファイルの更新日時が内部ファイルの更新日時より新しい
                // 3. 内部ファイルのサイズが 0
                isContentModified = (externalSize > 0 && externalSize != book.fileSize) ||
                        (externalSize > 0 && externalSize != internalSize) ||
                        (externalModified > 0 && internalModified > 0 && externalModified > internalModified) ||
                        internalSize == 0L
            }

            if (isContentModified && doc != null) {
                android.util.Log.d("BookRepository", "syncBookFromSource: Detected modification for ${book.title} (extSize=$externalSize, bookSize=${book.fileSize})")
                // 外部ファイルから内部ストレージへ最新データを上書きコピー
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

                // 話数が増加した場合は既読ステータスを読書中に戻す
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
                android.util.Log.d("BookRepository", "syncBookFromSource: Successfully updated book ${book.title} with totalChapters: $updatedTotalChapters (was ${book.totalChapters})")
                return@withContext updatedBook
            } else {
                // ファイル実体に変化はないが、DBメタデータ（総話数・フォルダID等）に補正が必要な場合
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
            android.util.Log.e("BookRepository", "Error in syncBookFromSource for ${book.id}: ${e.message}", e)
            null
        }
    }

    suspend fun cleanupMissingBooks(
        foundSourceUris: Set<String> = emptySet(),
        foundSourcePaths: Set<String> = emptySet(),
        scannedTreeUris: Set<String> = emptySet(),
        scannedSourceFolders: Boolean = false
    ) = withContext(Dispatchers.IO) {
        try {
            val allBooks = bookDao.getAllBooksDirect()
            for (book in allBooks) {
                var shouldDelete = false
                
                if (book.sourceUri != null) {
                    val uri = Uri.parse(book.sourceUri)
                    val resolvedFile = resolvePathFromUri(uri)
                    val resolvedPath = resolvedFile?.absolutePath
                    val physicalFileExists = (resolvedFile != null && resolvedFile.exists()) || try {
                        context.contentResolver.openInputStream(uri)?.use { true } ?: false
                    } catch (_: Exception) {
                        false
                    }

                    if (scannedSourceFolders) {
                        // スキャン完了したツリーフォルダに属しているか判定
                        val isFromScannedFolder = scannedTreeUris.any { treeUriStr ->
                            val rootId = Uri.parse(treeUriStr).lastPathSegment ?: ""
                            book.sourceUri.contains(rootId) || 
                            book.sourceUri.startsWith(treeUriStr) ||
                            (resolvedPath != null && resolvePathFromUri(Uri.parse(treeUriStr))?.let { resolvedPath.startsWith(it.absolutePath) } == true)
                        }

                        if (isFromScannedFolder) {
                            // スキャンが完了したツリー内に属する書籍で、スキャン結果の集合（URIまたはパス）に存在しない場合は外部で削除されたと判定
                            val inFoundUris = foundSourceUris.contains(book.sourceUri)
                            val inFoundPaths = resolvedPath != null && foundSourcePaths.contains(resolvedPath)
                            if (!inFoundUris && !inFoundPaths) {
                                shouldDelete = true
                            }
                        } else {
                            // スキャン対象外の外部URIの場合、実体ファイルの存在を確認（実体がなければ削除）
                            if (!physicalFileExists) {
                                shouldDelete = true
                            }
                        }
                    } else {
                        // 整合性チェック時（監視フォルダ未設定など）：実体ファイルが存在しない場合は削除
                        if (!physicalFileExists) {
                            shouldDelete = true
                        }
                    }
                } else {
                    // sourceUriなし（手動直接インポート）：内部実体ファイルが存在しない場合は削除
                    val internalFile = File(book.filePath)
                    if (!internalFile.exists() || internalFile.length() == 0L) {
                        shouldDelete = true
                    }
                }

                // 共通安全ガード: 内部ストレージの実体ファイルが存在しない書籍はリーダーで開けないため削除
                val internalFile = File(book.filePath)
                if (!internalFile.exists() || internalFile.length() == 0L) {
                    shouldDelete = true
                }

                if (shouldDelete) {
                    android.util.Log.d("BookRepository", "cleanupMissingBooks: Removing ghost book id=${book.id} (${book.title})")
                    deleteBookInternal(book, deleteSourceFile = false)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * ライブラリ全体の重複書籍の統合および存在しない書籍（ゴースト本）の一括クリーンアップを実行する。
     * 【設計意図】
     * ユーザーが設定画面やメンテナンス操作から手動で即座にライブラリの整合性を修復できるようにします。
     * @return Pair(統合された重複冊数, 削除されたゴースト冊数)
     */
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
            var changed = true
            while (changed) {
                changed = false
                val currentFolders = folderDao.getAllFoldersDirect()
                val currentBooks = bookDao.getAllBooksDirect()
                for (folder in currentFolders) {
                    val hasBooks = currentBooks.any { it.folderId == folder.id }
                    val hasSubFolders = currentFolders.any { it.parentFolderId == folder.id }
                    if (!hasBooks && !hasSubFolders) {
                        folderDao.delete(folder)
                        changed = true
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun importFromFolder(treeUri: Uri, folderId: String?): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext Result.failure(Exception("Failed to open folder"))
            val files = rootDoc.listFiles()
            var importedCount = 0

            for (file in files) {
                if (file.isFile) {
                    val name = file.name?.lowercase() ?: continue
                    if (name.endsWith(".epub") || name.endsWith(".cbz")) {
                        val result = importBook(file.uri, folderId, sourceUri = file.uri.toString())
                        if (result.isSuccess) {
                            importedCount++
                        }
                    }
                }
            }
            deduplicateAndMergeBooks()
            Result.success(importedCount)
        } catch (e: Exception) {
            Result.failure(e)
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
            org.json.JSONObject(book.chapterProgressJson)
        } catch (_: Exception) {
            org.json.JSONObject()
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

        // Also record as last read book in app settings
        val settings = getAppSettingsDirect() ?: AppSettings()
        updateAppSettings(settings.copy(lastReadBookId = bookId))
        cc.namekuji.tumugi.widget.TumugiWidgetProvider.triggerUpdate(context)
    }

    suspend fun deleteBook(book: Book) = withContext(Dispatchers.IO) {
        deleteBookInternal(book, deleteSourceFile = true)
    }

    /**
     * 書籍データを削除する内部共通処理。
     * @param deleteSourceFile ユーザーによる明示的な本棚削除時は true、
     *                          外部で既に消失している書籍のクリーンアップ時は false を指定。
     */
    private suspend fun deleteBookInternal(book: Book, deleteSourceFile: Boolean) {
        // 1. 内部ストレージの実体ファイルを削除
        val file = File(book.filePath)
        if (file.exists()) {
            file.delete()
        }
        if (book.formatType == BookFormat.CBZ) {
            CbzParser.clearCache(context, book.id)
        }
        // 2. カバー画像を削除
        book.coverImagePath?.let { cPath ->
            val cFile = File(cPath)
            if (cFile.exists()) {
                cFile.delete()
            }
        }
        // 3. 外部ストレージの元ファイルを削除（ユーザー操作時）
        if (deleteSourceFile && book.sourceUri != null) {
            val uri = Uri.parse(book.sourceUri)
            val resolvedFile = resolvePathFromUri(uri)
            val resolvedPath = resolvedFile?.absolutePath

            // 削除した書籍のURI/パスを無視リストに登録（自動スキャンでのゾンビ再インポート防止）
            addIgnoredSourceUri(book.sourceUri, resolvedPath ?: "")

            try {
                var deleted = false
                // A. 直接ファイルパスによる物理削除
                if (resolvedFile != null && resolvedFile.exists()) {
                    try {
                        deleted = resolvedFile.delete()
                    } catch (e: Exception) {
                        android.util.Log.d("BookRepository", "Direct File.delete failed: ${e.message}")
                    }
                }
                // B. DocumentsContract での削除試行（SAFツリーURI対応）
                if (!deleted) {
                    try {
                        deleted = DocumentsContract.deleteDocument(context.contentResolver, uri)
                    } catch (e: Exception) {
                        android.util.Log.d("BookRepository", "DocumentsContract.deleteDocument failed: ${e.message}")
                    }
                }
                // C. DocumentFile での削除試行
                if (!deleted) {
                    try {
                        val doc = DocumentFile.fromSingleUri(context, uri)
                        if (doc != null && doc.exists()) {
                            deleted = doc.delete()
                        }
                    } catch (e: Exception) {
                        android.util.Log.d("BookRepository", "DocumentFile.delete failed: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("BookRepository", "Failed to delete source file for book ${book.id}: ${e.message}")
            }
        }
        // 4. しおりとDBレコードを削除
        bookDao.deleteBookmarksForBook(book.id)
        bookDao.delete(book)

        // 5. 最後に読んだ本の設定更新
        val settings = getAppSettingsDirect()
        if (settings?.lastReadBookId == book.id) {
            updateAppSettings(settings.copy(lastReadBookId = null))
            cc.namekuji.tumugi.widget.TumugiWidgetProvider.triggerUpdate(context)
        }
    }

    suspend fun ensureCoversExtracted() = withContext(Dispatchers.IO) {
        try {
            val books = bookDao.getAllBooksDirect()
            for (book in books) {
                if (book.coverImagePath == null || !File(book.coverImagePath).exists()) {
                    val path = when (book.formatType) {
                        BookFormat.CBZ -> CbzParser.extractCover(context, book.id, book.filePath)
                        BookFormat.EPUB -> {
                            val info = EpubParser.parse(book.filePath, context, book.id)
                            info.coverImagePath
                        }
                    }
                    if (path != null) {
                        bookDao.insert(book.copy(coverImagePath = path))
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * すべての登録済み書籍（手動インポート含む）の内部ストレージ実体ファイルを点検し、
     * ファイルサイズの変更や未設定の総話数（totalChapters）があれば再パースして更新する。
     */
    suspend fun checkAndRefreshAllBooks(): Int = withContext(Dispatchers.IO) {
        var updatedCount = 0
        try {
            val books = bookDao.getAllBooksDirect()
            for (book in books) {
                // 1. sourceUri があれば外部ファイルからの同期を試みる
                if (book.sourceUri != null) {
                    val synced = syncBookFromSource(book)
                    if (synced != null) {
                        updatedCount++
                        continue
                    }
                }

                // 2. 内部ストレージ直接配置のファイルチェック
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
                        android.util.Log.e("BookRepository", "Failed to check book ${book.id}: ${e.message}")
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
                    android.util.Log.d("BookRepository", "Refreshed book ${book.title}: totalChapters=$updatedTotalChapters, fileSize=$updatedFileSize")
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("BookRepository", "Error during checkAndRefreshAllBooks: ${e.message}", e)
        }
        updatedCount
    }

    suspend fun clearAllCaches() = withContext(Dispatchers.IO) {
        CbzParser.clearAllCaches(context)
        try {
            val coversDir = File(context.filesDir, "covers")
            if (coversDir.exists()) {
                coversDir.deleteRecursively()
            }
            val books = bookDao.getAllBooksDirect()
            for (book in books) {
                bookDao.insert(book.copy(coverImagePath = null))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun reScanFromScratch(): Result<Int> = withContext(Dispatchers.IO) {
        try {
            clearIgnoredSourceUris()
            val books = bookDao.getAllBooksDirect()
            for (book in books) {
                val file = File(book.filePath)
                if (file.exists()) {
                    file.delete()
                }
                if (book.formatType == BookFormat.CBZ) {
                    CbzParser.clearCache(context, book.id)
                }
            }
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
            } catch (e: Exception) {}
            if (name == null) {
                val cursor = context.contentResolver.query(uri, null, null, null, null)
                cursor?.use {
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
        // もし取得した名前がUUID形式の場合は、URI全体をデコードして末尾のファイル名抽出を試みる
        if (currentName != null && currentName.length == 36 && currentName.contains("-")) {
            try {
                val decodedStr = Uri.decode(uri.toString())
                val lastSegment = decodedStr.substringAfterLast('/')
                if (lastSegment.contains('.') && !lastSegment.contains('%')) {
                    name = lastSegment
                }
            } catch (e: Exception) {}
        }
        return name
    }

    // Book update
    suspend fun updateBook(book: Book) = withContext(Dispatchers.IO) {
        bookDao.insert(book)
    }

    // Bookmark operations
    fun getBookmarks(bookId: String): Flow<List<Bookmark>> = bookDao.getBookmarksForBook(bookId)
    suspend fun getBookmarksDirect(bookId: String): List<Bookmark> = bookDao.getBookmarksForBookDirect(bookId)
    suspend fun insertBookmark(bookmark: Bookmark) = withContext(Dispatchers.IO) {
        bookDao.insertBookmark(bookmark)
    }
    suspend fun deleteBookmark(bookmark: Bookmark) = withContext(Dispatchers.IO) {
        bookDao.deleteBookmark(bookmark)
    }
    suspend fun deleteBookmarksForBook(bookId: String) = withContext(Dispatchers.IO) {
        bookDao.deleteBookmarksForBook(bookId)
    }

    // Backup & Restore
    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val settings = getAppSettingsDirect() ?: AppSettings()
        val folders = folderDao.getAllFoldersDirect()
        val books = bookDao.getAllBooksDirect()
        val bookmarks = bookDao.getAllBookmarksDirect()
        val backupData = cc.namekuji.tumugi.util.BackupData(
            version = 20,
            exportedAt = System.currentTimeMillis(),
            appSettings = settings,
            folders = folders,
            books = books,
            bookmarks = bookmarks
        )
        com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(backupData)
    }

    suspend fun importBackupJson(json: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val backup = com.google.gson.Gson().fromJson(json, cc.namekuji.tumugi.util.BackupData::class.java) ?: return@withContext false
            
            // App settings
            backup.appSettings?.let {
                appSettingsDao.insert(it.copy(id = 1))
            }

            // Folders
            for (f in backup.folders) {
                folderDao.insert(f)
            }

            // Books
            val existing = bookDao.getAllBooksDirect().associateBy { it.id }
            for (b in backup.books) {
                if (existing.containsKey(b.id)) {
                    bookDao.update(b)
                } else {
                    bookDao.insert(b)
                }
            }

            // Bookmarks
            for (bm in backup.bookmarks) {
                bookDao.insertBookmark(bm)
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * ライブラリから削除された書籍の孤立カバー画像ファイルや、
     * CBZ展開時の一時キャッシュファイルを検索して物理削除する。
     * @return 削除された不要ファイル数
     */
    suspend fun cleanupOrphanedCache(): Int = withContext(Dispatchers.IO) {
        var deletedCount = 0
        val allBooks = bookDao.getAllBooksDirect()
        val activeCoverPaths = allBooks.mapNotNull { it.coverImagePath }.toSet()
        
        // 1. カバー画像フォルダの孤立ファイル削除
        val coversDir = File(context.filesDir, "covers")
        if (coversDir.exists() && coversDir.isDirectory) {
            coversDir.listFiles()?.forEach { file ->
                if (!activeCoverPaths.contains(file.absolutePath)) {
                    if (file.delete()) deletedCount++
                }
            }
        }
        
        // 2. 一時展開CBZキャッシュのクリーンアップ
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
     * - 日付（LocalDate）ベースで正確に分離し、過去データの引き継ぎ誤りを防止。
     * - 1日あたり最大24時間(86400秒)のクランプガードにより異常値を防止。
     */
    suspend fun incrementReadingStats(seconds: Long, charactersCount: Long = 0L) = withContext(Dispatchers.IO) {
        val settings = getAppSettingsDirect() ?: AppSettings()
        val today = java.time.LocalDate.now()
        val todayStr = today.toString()
        val yesterdayStr = today.minusDays(1).toString()

        val historyJsonStr = settings.statsReadingTimeHistoryJson
        val historyJson = try {
            org.json.JSONObject(historyJsonStr)
        } catch (e: Exception) {
            org.json.JSONObject()
        }

        // 1日の上限を24時間(86400秒)にクランプ
        val currentTodayVal = if (historyJson.has(todayStr)) historyJson.getLong(todayStr) else 0L
        val newTodaySeconds = (currentTodayVal + seconds).coerceAtMost(86400L)
        historyJson.put(todayStr, newTodaySeconds)

        // 過去の日付データで異常値（86400秒超）があればクランプして修正
        val yesterdaySeconds = (if (historyJson.has(yesterdayStr)) historyJson.getLong(yesterdayStr) else 0L).coerceAtMost(86400L)
        if (historyJson.has(yesterdayStr) && historyJson.getLong(yesterdayStr) > 86400L) {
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

        val updated = settings.copy(
            statsReadingTimeToday = newTodaySeconds,
            statsReadingTimeYesterday = yesterdaySeconds,
            statsReadingTimeCumulative = settings.statsReadingTimeCumulative + seconds,
            statsLastActiveDay = todayStr,
            statsReadCharacters = settings.statsReadCharacters + charactersCount,
            statsReadingTimeHistoryJson = historyJson.toString()
        )
        updateAppSettings(updated)
        cc.namekuji.tumugi.widget.ReadingTimeWidgetProvider.triggerUpdate(context)
    }
}
