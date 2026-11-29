package cc.namekuji.tumugi.ui.bookshelf

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.Book
import cc.namekuji.tumugi.data.BookFormat
import cc.namekuji.tumugi.data.BookRepository
import cc.namekuji.tumugi.data.Folder
import cc.namekuji.tumugi.data.ReadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class BookshelfViewModel(private val repository: BookRepository) : ViewModel() {

    val appSettings: StateFlow<AppSettings> = repository.appSettings
        .map { it ?: AppSettings() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val currentFolderId = MutableStateFlow<String?>(null)
    val formatFilter = MutableStateFlow("all")
    val isSyncing: StateFlow<Boolean> = repository.isScanning

    private val allBooks = repository.allBooks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val allFolders = repository.allFolders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class BookshelfSettingsSlice(
        val sortType: Int = 0,
        val statusFilter: String = "ALL",
        val tagFilter: String = "ALL",
        val pinFavorites: Boolean = true,
        val isFoldersCollapsed: Boolean = false,
        val isBooksCollapsed: Boolean = false
    )

    private val bookshelfSettings = repository.appSettings
        .map { s ->
            val settings = s ?: AppSettings()
            BookshelfSettingsSlice(
                sortType = settings.bookshelfSortType,
                statusFilter = settings.bookshelfStatusFilter,
                tagFilter = settings.bookshelfTagFilter,
                pinFavorites = settings.bookshelfPinFavorites,
                isFoldersCollapsed = settings.isFoldersCollapsed,
                isBooksCollapsed = settings.isBooksCollapsed
            )
        }
        .distinctUntilChanged()

    init {
        viewModelScope.launch {
            val startup = repository.getAppSettingsDirect()?.startupScreen
            when (startup) {
                "BOOKSHELF_EPUB" -> formatFilter.value = "epub"
                "BOOKSHELF_CBZ" -> formatFilter.value = "cbz"
            }
            repository.scanFoldersIfInitial()
        }
    }

    fun syncLibrary() {
        viewModelScope.launch {
            if (isSyncing.value) return@launch
            repository.scanFolders()
        }
    }

    private fun folderContainsFormat(
        folderId: String,
        format: BookFormat,
        booksByFolder: Map<String?, List<Book>>,
        foldersByParent: Map<String?, List<Folder>>,
        visited: MutableSet<String> = mutableSetOf()
    ): Boolean {
        if (!visited.add(folderId)) return false
        if (booksByFolder[folderId]?.any { it.formatType == format } == true) return true
        return foldersByParent[folderId]?.any {
            folderContainsFormat(it.id, format, booksByFolder, foldersByParent, visited)
        } == true
    }

    private fun folderContainsFavorite(
        folderId: String,
        booksByFolder: Map<String?, List<Book>>,
        foldersByParent: Map<String?, List<Folder>>,
        visited: MutableSet<String> = mutableSetOf()
    ): Boolean {
        if (!visited.add(folderId)) return false
        if (booksByFolder[folderId]?.any { it.isFavorite } == true) return true
        return foldersByParent[folderId]?.any {
            folderContainsFavorite(it.id, booksByFolder, foldersByParent, visited)
        } == true
    }

    private fun collectFolderCovers(
        folderId: String,
        booksByFolder: Map<String?, List<Book>>,
        foldersByParent: Map<String?, List<Folder>>,
        visited: MutableSet<String> = mutableSetOf(),
        covers: MutableList<String> = mutableListOf()
    ): List<String> {
        if (!visited.add(folderId) || covers.size >= 4) return covers
        booksByFolder[folderId].orEmpty().forEach { book ->
            val path = book.coverImagePath
            if (!path.isNullOrBlank() && covers.size < 4 && !covers.contains(path)) {
                val exists = try { File(path).exists() } catch (_: Exception) { false }
                if (exists) covers.add(path)
            }
        }
        if (covers.size < 4) {
            foldersByParent[folderId].orEmpty().forEach { sub ->
                collectFolderCovers(sub.id, booksByFolder, foldersByParent, visited, covers)
            }
        }
        return covers
    }

    val bookshelfItems: StateFlow<BookshelfUiState> = combine(
        currentFolderId,
        formatFilter,
        allBooks,
        allFolders,
        bookshelfSettings
    ) { folderId, filter, books, folders, prefs ->
        val booksByFolder = books.groupBy { it.folderId }
        val foldersByParent = folders.groupBy { it.parentFolderId }

        val baseFolders = foldersByParent[folderId].orEmpty()
        val filteredFolders = when (filter) {
            "epub" -> baseFolders.filter { folderContainsFormat(it.id, BookFormat.EPUB, booksByFolder, foldersByParent) }
            "cbz" -> baseFolders.filter { folderContainsFormat(it.id, BookFormat.CBZ, booksByFolder, foldersByParent) }
            "fav" -> baseFolders.filter { folderContainsFavorite(it.id, booksByFolder, foldersByParent) }
            else -> baseFolders
        }

        val folderBooks = booksByFolder[folderId].orEmpty()
        val formatFilteredBooks = when (filter) {
            "epub" -> folderBooks.filter { it.formatType == BookFormat.EPUB }
            "cbz" -> folderBooks.filter { it.formatType == BookFormat.CBZ }
            "fav" -> folderBooks.filter { it.isFavorite }
            else -> folderBooks
        }

        val statusFilteredBooks = when (prefs.statusFilter) {
            "UNREAD" -> formatFilteredBooks.filter { it.readStatus == ReadStatus.UNREAD }
            "READING" -> formatFilteredBooks.filter { it.readStatus == ReadStatus.READING }
            "COMPLETED" -> formatFilteredBooks.filter { it.readStatus == ReadStatus.COMPLETED }
            else -> formatFilteredBooks
        }

        val tagFilteredBooks = if (prefs.tagFilter == "ALL") {
            statusFilteredBooks
        } else {
            statusFilteredBooks.filter { book ->
                book.tags.split(",").any { it.trim() == prefs.tagFilter }
            }
        }

        val baseSorted = when (prefs.sortType) {
            1 -> tagFilteredBooks.sortedBy { it.title.lowercase() }
            2 -> tagFilteredBooks.sortedByDescending { it.title.lowercase() }
            3 -> tagFilteredBooks.sortedByDescending { it.addedAt }
            4 -> tagFilteredBooks.sortedByDescending { it.fileSize }
            5 -> tagFilteredBooks.sortedByDescending { it.progressFraction }
            6 -> tagFilteredBooks.sortedBy { it.author.lowercase() }
            else -> tagFilteredBooks.sortedByDescending { it.lastReadAt }
        }

        val sortedBooks = if (prefs.pinFavorites) {
            val (favorites, others) = baseSorted.partition { it.isFavorite }
            favorites + others
        } else {
            baseSorted
        }

        val distinctFolders = filteredFolders.distinctBy { it.id }
        val distinctBooks = sortedBooks.distinctBy { it.id }
        val favorites = books.filter { it.isFavorite }.sortedByDescending { it.lastReadAt }.distinctBy { it.id }
        val recents = books.filter { it.lastReadAt > 0 }.sortedByDescending { it.lastReadAt }.distinctBy { it.id }
        val lastBook = recents.firstOrNull()
        val folderCovers = distinctFolders.associate { folder ->
            folder.id to collectFolderCovers(folder.id, booksByFolder, foldersByParent)
        }

        BookshelfUiState(
            folders = distinctFolders,
            books = distinctBooks,
            favoriteBooks = favorites,
            recentBooks = recents,
            lastReadBook = lastBook,
            folderCovers = folderCovers,
            isFoldersCollapsed = prefs.isFoldersCollapsed,
            isBooksCollapsed = prefs.isBooksCollapsed,
            allBooks = books,
            allFolders = folders,
            formatFilter = filter,
            isLoading = false
        )
    }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BookshelfUiState(isLoading = true))

    fun selectFolder(folderId: String?) {
        currentFolderId.value = folderId
    }

    fun navigateUp() {
        val curId = currentFolderId.value ?: return
        val parentId = allFolders.value.find { it.id == curId }?.parentFolderId
        currentFolderId.value = parentId
    }

    fun createFolder(name: String) {
        viewModelScope.launch {
            repository.createFolder(name, currentFolderId.value)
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

    fun clearAllReadingHistory() {
        viewModelScope.launch {
            repository.clearAllReadingHistory()
        }
    }

    fun resetFilters() {
        viewModelScope.launch {
            repository.mutateAppSettings {
                it.copy(bookshelfStatusFilter = "ALL", bookshelfTagFilter = "ALL")
            }
        }
    }

    fun toggleFoldersCollapsed() {
        viewModelScope.launch {
            repository.mutateAppSettings { it.copy(isFoldersCollapsed = !it.isFoldersCollapsed) }
        }
    }

    fun toggleBooksCollapsed() {
        viewModelScope.launch {
            repository.mutateAppSettings { it.copy(isBooksCollapsed = !it.isBooksCollapsed) }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            repository.mutateAppSettings(transform)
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

@Immutable
data class BookshelfUiState(
    val folders: List<Folder> = emptyList(),
    val books: List<Book> = emptyList(),
    val favoriteBooks: List<Book> = emptyList(),
    val recentBooks: List<Book> = emptyList(),
    val lastReadBook: Book? = null,
    val folderCovers: Map<String, List<String>> = emptyMap(),
    val isFoldersCollapsed: Boolean = false,
    val isBooksCollapsed: Boolean = false,
    val allBooks: List<Book> = emptyList(),
    val allFolders: List<Folder> = emptyList(),
    val formatFilter: String = "all",
    val isLoading: Boolean = true
)
