package cc.namekuji.tumugi.ui.bookshelf

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.namekuji.tumugi.data.Book
import cc.namekuji.tumugi.data.BookRepository
import cc.namekuji.tumugi.data.Folder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class BookshelfViewModel(private val repository: BookRepository) : ViewModel() {

    val appSettings: StateFlow<cc.namekuji.tumugi.data.AppSettings> = repository.appSettings
        .map { it ?: cc.namekuji.tumugi.data.AppSettings() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), cc.namekuji.tumugi.data.AppSettings())

    val currentFolderId = MutableStateFlow<String?>(null)

    private val allBooks = repository.allBooks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val allFolders = repository.allFolders.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val formatFilter = MutableStateFlow("all")
    val isSyncing = MutableStateFlow(false)
    val searchQuery = MutableStateFlow("")
    val isSelectionMode = MutableStateFlow(false)
    val selectedBookIds = MutableStateFlow<Set<String>>(emptySet())

    init {
        viewModelScope.launch {
            syncLibrary()
            val startup = repository.getAppSettingsDirect()?.startupScreen
            if (startup != null) {
                when (startup) {
                    "BOOKSHELF_EPUB" -> formatFilter.value = "epub"
                    "BOOKSHELF_CBZ" -> formatFilter.value = "cbz"
                }
            }
        }
    }

    fun syncLibrary() {
        viewModelScope.launch {
            isSyncing.value = true
            repository.scanFolders()
            isSyncing.value = false
        }
    }

    private fun folderContainsFormat(folderId: String, format: cc.namekuji.tumugi.data.BookFormat, books: List<Book>, folders: List<Folder>): Boolean {
        if (books.any { it.folderId == folderId && it.formatType == format }) return true
        val subfolders = folders.filter { it.parentFolderId == folderId }
        return subfolders.any { folderContainsFormat(it.id, format, books, folders) }
    }

    private data class FilterParams(
        val folderId: String?,
        val filter: String,
        val query: String,
        val selMode: Boolean,
        val selIds: Set<String>
    )

    private val filterParams = combine(
        currentFolderId,
        formatFilter,
        searchQuery,
        isSelectionMode,
        selectedBookIds
    ) { folderId, filter, query, selMode, selIds ->
        FilterParams(folderId, filter, query, selMode, selIds)
    }

    val bookshelfItems: StateFlow<BookshelfUiState> = combine(
        filterParams,
        allBooks,
        allFolders,
        repository.appSettings
    ) { params, books, folders, settings ->
        val folderId = params.folderId
        val filter = params.filter
        val query = params.query
        val selMode = params.selMode
        val selIds = params.selIds

        val baseFolders = if (folderId == null) {
            folders.filter { it.parentFolderId == null }
        } else {
            folders.filter { it.parentFolderId == folderId }
        }

        val filteredFolders = when (filter) {
            "epub" -> baseFolders.filter { folderContainsFormat(it.id, cc.namekuji.tumugi.data.BookFormat.EPUB, books, folders) }
            "fav" -> baseFolders.filter { folder -> books.any { it.folderId == folder.id && it.isFavorite } }
            else -> baseFolders
        }

        val folderBooks = if (query.isNotBlank()) {
            books
        } else if (folderId == null) {
            books.filter { it.folderId == null }
        } else {
            books.filter { it.folderId == folderId }
        }

        val formatFilteredBooks = when (filter) {
            "epub" -> folderBooks.filter { it.formatType == cc.namekuji.tumugi.data.BookFormat.EPUB }
            "fav" -> folderBooks.filter { it.isFavorite }
            else -> folderBooks
        }

        // 0. Search Query Filter
        val queryFilteredBooks = if (query.isBlank()) {
            formatFilteredBooks
        } else {
            val q = query.trim().lowercase()
            formatFilteredBooks.filter {
                it.title.lowercase().contains(q) ||
                it.author.lowercase().contains(q) ||
                (it.seriesTitle?.lowercase()?.contains(q) == true) ||
                it.tags.lowercase().contains(q)
            }
        }

        // 1. Status Filter
        val statusFilteredBooks = when (settings?.bookshelfStatusFilter ?: "ALL") {
            "UNREAD" -> queryFilteredBooks.filter { it.readStatus == cc.namekuji.tumugi.data.ReadStatus.UNREAD }
            "READING" -> queryFilteredBooks.filter { it.readStatus == cc.namekuji.tumugi.data.ReadStatus.READING }
            "COMPLETED" -> queryFilteredBooks.filter { it.readStatus == cc.namekuji.tumugi.data.ReadStatus.COMPLETED }
            else -> queryFilteredBooks
        }

        // 2. Tag Filter
        val tagFilter = settings?.bookshelfTagFilter ?: "ALL"
        val tagFilteredBooks = if (tagFilter == "ALL") {
            statusFilteredBooks
        } else {
            statusFilteredBooks.filter { book ->
                val tagsList = book.tags.split(",").map { it.trim() }
                tagsList.contains(tagFilter)
            }
        }

        // 3. Sorting (0: Recently Read, 1: Title ASC, 2: Title DESC, 3: AddedAt, 4: FileSize, 5: Progress, 6: Author)
        val baseSorted = when (settings?.bookshelfSortType ?: 0) {
            1 -> tagFilteredBooks.sortedBy { it.title.lowercase() }
            2 -> tagFilteredBooks.sortedByDescending { it.title.lowercase() }
            3 -> tagFilteredBooks.sortedByDescending { it.addedAt }
            4 -> tagFilteredBooks.sortedByDescending { it.fileSize }
            5 -> tagFilteredBooks.sortedByDescending {
                if (it.totalChapters > 0) (it.currentChapterIndex.toFloat() / it.totalChapters) else 0f
            }
            6 -> tagFilteredBooks.sortedBy { it.author.lowercase() }
            else -> tagFilteredBooks.sortedByDescending { it.lastReadAt }
        }

        val sortedBooks = if (settings?.bookshelfPinFavorites == true) {
            val (favorites, others) = baseSorted.partition { it.isFavorite }
            favorites + others
        } else {
            baseSorted
        }

        // 【設計意図】
        // Compose の LazyColumn/LazyVerticalGrid で items(key = ...) を指定する際、
        // 万が一DBやクエリ結果に同一IDが重複して含まれると IllegalArgumentException でアプリがクラッシュします。
        // 本棚表示の安定性を完全に保証するため、UIステート発行直前に distinctBy { it.id } でユニーク性を担保します。
        val distinctFolders = filteredFolders.distinctBy { it.id }
        val distinctBooks = sortedBooks.distinctBy { it.id }
        val favorites = books.filter { it.isFavorite }.sortedByDescending { it.lastReadAt }.distinctBy { it.id }
        val recents = books.filter { it.lastReadAt > 0 }.sortedByDescending { it.lastReadAt }.distinctBy { it.id }
        val lastBook = recents.firstOrNull()

        BookshelfUiState(
            folders = distinctFolders,
            books = distinctBooks,
            favoriteBooks = favorites,
            recentBooks = recents,
            lastReadBook = lastBook,
            isFoldersCollapsed = settings?.isFoldersCollapsed ?: false,
            isBooksCollapsed = settings?.isBooksCollapsed ?: false,
            allBooks = books,
            allFolders = folders,
            formatFilter = filter,
            searchQuery = query,
            isSelectionMode = selMode,
            selectedBookIds = selIds,
            isLoading = false
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BookshelfUiState(isLoading = true))

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    // ─────────────────────────────────────
    // 一括選択操作 (Batch Operations)
    // ─────────────────────────────────────
    fun toggleSelectionMode(enable: Boolean? = null) {
        val next = enable ?: !isSelectionMode.value
        isSelectionMode.value = next
        if (!next) {
            selectedBookIds.value = emptySet()
        }
    }

    fun toggleBookSelection(bookId: String) {
        val current = selectedBookIds.value.toMutableSet()
        if (current.contains(bookId)) {
            current.remove(bookId)
        } else {
            current.add(bookId)
        }
        selectedBookIds.value = current
        if (current.isNotEmpty() && !isSelectionMode.value) {
            isSelectionMode.value = true
        }
    }

    fun selectAllBooks() {
        val visibleIds = bookshelfItems.value.books.map { it.id }.toSet()
        selectedBookIds.value = visibleIds
    }

    fun clearSelection() {
        selectedBookIds.value = emptySet()
        isSelectionMode.value = false
    }

    fun batchDeleteSelected() {
        val ids = selectedBookIds.value
        viewModelScope.launch {
            val all = allBooks.value
            for (id in ids) {
                all.find { it.id == id }?.let { repository.deleteBook(it) }
            }
            clearSelection()
        }
    }

    fun batchMoveSelectedToFolder(targetFolderId: String?) {
        val ids = selectedBookIds.value
        viewModelScope.launch {
            val all = allBooks.value
            for (id in ids) {
                all.find { it.id == id }?.let {
                    repository.updateBook(it.copy(folderId = targetFolderId))
                }
            }
            clearSelection()
        }
    }

    fun batchMarkSelectedReadStatus(status: cc.namekuji.tumugi.data.ReadStatus) {
        val ids = selectedBookIds.value
        viewModelScope.launch {
            val all = allBooks.value
            for (id in ids) {
                all.find { it.id == id }?.let {
                    repository.updateBook(it.copy(readStatus = status))
                }
            }
            clearSelection()
        }
    }

    fun selectFolder(folderId: String?) {
        currentFolderId.value = folderId
    }

    fun setFilter(filter: String) {
        formatFilter.value = filter
        val folderId = currentFolderId.value
        if (folderId != null && filter != "all") {
            val targetFormat = if (filter == "epub") cc.namekuji.tumugi.data.BookFormat.EPUB else cc.namekuji.tumugi.data.BookFormat.CBZ
            val contains = folderContainsFormat(folderId, targetFormat, allBooks.value, allFolders.value)
            if (!contains) {
                currentFolderId.value = null
            }
        }
    }

    fun createFolder(name: String) {
        viewModelScope.launch {
            repository.createFolder(name, currentFolderId.value)
        }
    }

    fun deleteFolder(folder: Folder) {
        viewModelScope.launch {
            repository.deleteFolder(folder)
        }
    }

    /**
     * 単一書籍ファイルを手動インポートする。
     * 【設計意図】
     * ファイルピッカーから選択されたURIをsourceUriとしても保持し、
     * 今後の自動スキャン時に同一ファイルとして照合可能にします。またインポート後に重複統合を実行します。
     */
    fun importBook(uri: Uri) {
        viewModelScope.launch {
            repository.importBook(uri, currentFolderId.value, sourceUri = uri.toString())
            repository.deduplicateAndMergeBooks()
        }
    }

    /**
     * 選択フォルダ内の全書籍を一括インポートする。
     */
    fun importFromFolder(treeUri: Uri) {
        viewModelScope.launch {
            repository.importFromFolder(treeUri, currentFolderId.value)
        }
    }

    fun deleteBook(book: Book) {
        viewModelScope.launch {
            repository.deleteBook(book)
        }
    }

    fun clearReadingHistory(book: Book) {
        viewModelScope.launch {
            repository.clearReadingHistory(book)
        }
    }

    fun toggleFoldersCollapsed() {
        viewModelScope.launch {
            val settings = repository.getAppSettingsDirect() ?: cc.namekuji.tumugi.data.AppSettings()
            repository.updateAppSettings(settings.copy(isFoldersCollapsed = !settings.isFoldersCollapsed))
        }
    }

    fun toggleBooksCollapsed() {
        viewModelScope.launch {
            val settings = repository.getAppSettingsDirect() ?: cc.namekuji.tumugi.data.AppSettings()
            repository.updateAppSettings(settings.copy(isBooksCollapsed = !settings.isBooksCollapsed))
        }
    }

    fun updateSettings(settings: cc.namekuji.tumugi.data.AppSettings) {
        viewModelScope.launch {
            repository.updateAppSettings(settings)
        }
    }

    fun updateBook(book: Book) {
        viewModelScope.launch {
            repository.updateBook(book)
        }
    }

    fun toggleFavorite(book: Book) {
        viewModelScope.launch {
            repository.updateBook(book.copy(isFavorite = !book.isFavorite))
        }
    }
}

data class BookshelfUiState(
    val folders: List<Folder> = emptyList(),
    val books: List<Book> = emptyList(),
    val favoriteBooks: List<Book> = emptyList(),
    val recentBooks: List<Book> = emptyList(),
    val lastReadBook: Book? = null,
    val isFoldersCollapsed: Boolean = false,
    val isBooksCollapsed: Boolean = false,
    val allBooks: List<Book> = emptyList(),
    val allFolders: List<Folder> = emptyList(),
    val formatFilter: String = "all",
    val searchQuery: String = "",
    val isSelectionMode: Boolean = false,
    val selectedBookIds: Set<String> = emptySet(),
    val isLoading: Boolean = true
)
