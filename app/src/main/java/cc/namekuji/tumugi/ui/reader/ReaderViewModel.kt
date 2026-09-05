package cc.namekuji.tumugi.ui.reader

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.Book
import cc.namekuji.tumugi.data.BookFormat
import cc.namekuji.tumugi.data.BookRepository
import cc.namekuji.tumugi.data.ReadStatus
import cc.namekuji.tumugi.model.CbzBookInfo
import cc.namekuji.tumugi.model.CbzParser
import cc.namekuji.tumugi.model.EpubBookInfo
import cc.namekuji.tumugi.model.EpubParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReaderViewModel(
    private val context: Context,
    private val repository: BookRepository,
    private val appScope: CoroutineScope
) : ViewModel() {

    private val _book = MutableStateFlow<Book?>(null)
    val book: StateFlow<Book?> = _book.asStateFlow()

    private val _epubInfo = MutableStateFlow<EpubBookInfo?>(null)
    val epubInfo: StateFlow<EpubBookInfo?> = _epubInfo.asStateFlow()

    val appSettings: StateFlow<AppSettings> = repository.appSettings
        .map { it ?: AppSettings() }
        .distinctUntilChanged { old, new ->
            old.copy(
                statsReadingTimeToday = 0,
                statsReadingTimeYesterday = 0,
                statsReadingTimeCumulative = 0,
                statsLastActiveDay = "",
                statsReadCharacters = 0,
                statsReadingTimeHistoryJson = ""
            ) == new.copy(
                statsReadingTimeToday = 0,
                statsReadingTimeYesterday = 0,
                statsReadingTimeCumulative = 0,
                statsLastActiveDay = "",
                statsReadCharacters = 0,
                statsReadingTimeHistoryJson = ""
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _currentChapterContent = MutableStateFlow("")
    val currentChapterContent: StateFlow<String> = _currentChapterContent.asStateFlow()

    private val _currentChapterScrollPos = MutableStateFlow(0f)
    val currentChapterScrollPos: StateFlow<Float> = _currentChapterScrollPos.asStateFlow()

    private val _showMenu = MutableStateFlow(false)
    val showMenu: StateFlow<Boolean> = _showMenu.asStateFlow()

    // 読書時間統計トラッキング用ステート
    private var lastActiveTime = 0L
    private var lastUserInteractionTime = System.currentTimeMillis()
    private var isReadingActive = true
    private var trackerJob: kotlinx.coroutines.Job? = null

    /**
     * ユーザー操作（タップ・スクロール・ページめくり・メニュー操作等）を記録し、
     * アイドル判定タイマーをリセットする。
     */
    fun recordUserInteraction() {
        lastUserInteractionTime = System.currentTimeMillis()
    }

    /**
     * 画面が非表示（バックグラウンド遷移、スリープ、画面離脱）になった際に
     * 読書トラッカートラッキングを一時停止し、不要な時間加算を防ぐ。
     */
    fun pauseReadingTracker() {
        isReadingActive = false
        trackerJob?.cancel()
        trackerJob = null
        lastActiveTime = 0L
    }

    /**
     * 画面が再表示（フォアグラウンド復帰）された際にトラッカーを再起動する。
     */
    fun resumeReadingTracker() {
        isReadingActive = true
        lastActiveTime = System.currentTimeMillis()
        lastUserInteractionTime = System.currentTimeMillis()
        startReadingTracker()
    }

    fun toggleMenu() {
        _showMenu.value = !_showMenu.value
        recordUserInteraction()
    }

    fun hideMenu() {
        _showMenu.value = false
        recordUserInteraction()
    }

    /**
     * 指定された書籍を開き、リーダー画面の初期表示を行う。
     * 【設計意図】
     * 外部ストレージ（SAF/DocumentFile）の存在確認や同期処理はI/Oが遅延しやすく、
     * 書籍タップ時に同期を同期的に待機すると「ずっとぐるぐるして読み込みが極端に遅い」原因となります。
     * そのため、ローカル内部ストレージに書籍ファイルが既に存在する場合は即座に開いてUIを表示し、
     * 外部ソースとの差分同期はバックグラウンドで行うことで、最速のオープン体験を提供します。
     */
    fun loadBook(bookId: String) {
        viewModelScope.launch {
            val rawBook = repository.getBookById(bookId) ?: return@launch
            val internalFile = java.io.File(rawBook.filePath)
            val bookData = if (internalFile.exists()) {
                // ローカル内部ストレージに実体がある場合は即座に開く
                rawBook
            } else {
                // 初回コピーなど実体が未同期の場合のみ外部から同期取得
                withContext(Dispatchers.IO) {
                    repository.syncBookFromSource(rawBook) ?: rawBook
                }
            }
            _book.value = bookData
            startReadingTracker()
            withContext(Dispatchers.IO) {
                val info = EpubParser.parse(bookData.filePath)
                _epubInfo.value = info
                if (info.chapters.isNotEmpty() && info.chapters.size != bookData.totalChapters) {
                    val updatedBook = bookData.copy(totalChapters = info.chapters.size)
                    _book.value = updatedBook
                    appScope.launch(Dispatchers.IO) {
                        repository.updateBook(updatedBook)
                    }
                }
                val savedProgress = bookData.getChapterProgress(bookData.currentChapterIndex) ?: bookData.scrollPosition
                loadEpubChapter(bookData.currentChapterIndex, savedProgress)

                // ローカルで即時表示完了後、外部ソースが存在する場合はバックグラウンドで最新化チェック
                if (internalFile.exists() && bookData.sourceUri != null) {
                    val synced = repository.syncBookFromSource(bookData)
                    if (synced != null && synced.totalChapters != bookData.totalChapters) {
                        val reloadedInfo = EpubParser.parse(synced.filePath)
                        _epubInfo.value = reloadedInfo
                        _book.value = synced
                    }
                }
            }
        }
    }

    /**
     * 10秒周期で読書時間を記録する定期タスクを開始する。
     * - 2分間無操作（放置状態）の場合は加算をスキップし、スリープ復帰時の暴走を防止。
     */
    fun startReadingTracker() {
        trackerJob?.cancel()
        lastActiveTime = System.currentTimeMillis()
        lastUserInteractionTime = System.currentTimeMillis()
        isReadingActive = true
        trackerJob = viewModelScope.launch {
            while (isActive) {
                kotlinx.coroutines.delay(10000L) // 10秒ごと
                if (isReadingActive) {
                    val now = System.currentTimeMillis()
                    // 2分間操作がなければアイドルとみなして加算をスキップ
                    val isIdle = (now - lastUserInteractionTime) > 120_000L
                    if (!isIdle) {
                        updateSessionTime(0L)
                    } else {
                        // アイドル時は現在時刻に同期し、復帰時の巨大delta発生を防止
                        lastActiveTime = now
                    }
                }
            }
        }
    }

    /**
     * 前回のタイムスタンプからの経過時間(秒)および読書文字数を集計リポジトリに保存する。
     * - 安全ガード: スリープ復帰時などに数十万秒が一度に加算されるのを防ぐため、
     *   1回の更新あたりの最大加算秒数を10秒にクランプしています。
     */
    fun updateSessionTime(charactersCount: Long) {
        val now = System.currentTimeMillis()
        if (lastActiveTime > 0L && isReadingActive) {
            val rawDelta = (now - lastActiveTime) / 1000L
            // 安全ガード: 1回の更新（10秒周期）で最大15秒以上のdeltaは絶対に加算しない（スリープ復帰時等の異常加算を完全防止）
            val delta = when {
                rawDelta <= 0L -> 0L
                rawDelta > 15L -> 10L
                else -> rawDelta
            }
            if (delta > 0 || charactersCount > 0) {
                viewModelScope.launch {
                    repository.incrementReadingStats(delta, charactersCount)
                }
            }
        }
        lastActiveTime = now
    }

    fun loadEpubChapter(chapterIndex: Int, initialScrollPos: Float? = null) {
        val currentBook = _book.value ?: return
        val info = _epubInfo.value ?: return
        if (chapterIndex in info.chapters.indices) {
            viewModelScope.launch(Dispatchers.IO) {
                val chapter = info.chapters[chapterIndex]
                val content = EpubParser.getChapterContent(currentBook.filePath, info.opfFolder, chapter.href, currentBook.encoding)
                val savedProgress = currentBook.getChapterProgress(chapterIndex)
                val targetScrollPos = initialScrollPos
                    ?: savedProgress
                    ?: if (chapterIndex < currentBook.currentChapterIndex) 1.0f else 0f

                _currentChapterScrollPos.value = targetScrollPos
                _currentChapterContent.value = content
                
                // 文字数カウント
                val cleanText = content.replace(Regex("<[^>]*>"), "")
                val charCount = cleanText.length.toLong()
                updateSessionTime(charCount)

                updateProgress(chapterIndex, targetScrollPos)
            }
        }
    }

    fun updateProgress(chapterIndex: Int, scrollPos: Float) {
        val currentBook = _book.value ?: return
        appScope.launch {
            val total = currentBook.totalChapters
            val status = if (chapterIndex >= total - 1 && scrollPos >= 0.9f) {
                ReadStatus.COMPLETED
            } else if (chapterIndex > 0 || scrollPos > 0.05f) {
                ReadStatus.READING
            } else {
                currentBook.readStatus
            }
            repository.updateProgress(currentBook.id, chapterIndex, scrollPos, status)

            val json = try {
                org.json.JSONObject(currentBook.chapterProgressJson)
            } catch (_: Exception) {
                org.json.JSONObject()
            }
            json.put(chapterIndex.toString(), scrollPos.toDouble())

            _book.value = _book.value?.copy(
                currentChapterIndex = chapterIndex,
                scrollPosition = scrollPos,
                readStatus = status,
                chapterProgressJson = json.toString()
            )
        }
    }

    fun updateSettings(settings: AppSettings) {
        viewModelScope.launch {
            repository.updateAppSettings(settings)
        }
    }

    // ─────────────────────────────────────
    // 検索機能
    // ─────────────────────────────────────
    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResultsCount = MutableStateFlow(0)
    val searchResultsCount: StateFlow<Int> = _searchResultsCount.asStateFlow()

    private val _currentSearchIndex = MutableStateFlow(0)
    val currentSearchIndex: StateFlow<Int> = _currentSearchIndex.asStateFlow()

    fun openSearch() {
        _isSearchActive.value = true
    }

    fun closeSearch() {
        _isSearchActive.value = false
        _searchQuery.value = ""
        _searchResultsCount.value = 0
        _currentSearchIndex.value = 0
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun updateSearchResults(count: Int, index: Int) {
        _searchResultsCount.value = count
        _currentSearchIndex.value = index
    }

    // ─────────────────────────────────────
    // TTS (音声読み上げ)
    // ─────────────────────────────────────
    private val ttsManager = cc.namekuji.tumugi.util.TtsManager(context)
    val isTtsPlaying: StateFlow<Boolean> = ttsManager.isPlaying
    val currentTtsSentenceIndex: StateFlow<Int> = ttsManager.currentSentenceIndex

    fun toggleTts() {
        if (isTtsPlaying.value) {
            ttsManager.pause()
        } else {
            val content = _currentChapterContent.value
            val settings = appSettings.value
            ttsManager.startReading(content, speed = settings.ttsSpeed, pitch = settings.ttsPitch)
        }
    }

    fun stopTts() {
        ttsManager.stop()
    }

    fun setTtsSpeed(speed: Float) {
        ttsManager.setSpeed(speed)
        updateSettings(appSettings.value.copy(ttsSpeed = speed))
    }

    // ─────────────────────────────────────
    // 読了推定時間
    // ─────────────────────────────────────
    private val _estimatedChapterMinutes = MutableStateFlow(1)
    val estimatedChapterMinutes: StateFlow<Int> = _estimatedChapterMinutes.asStateFlow()

    // ─────────────────────────────────────
    // 付箋・ハイライト・しおり関連メソッド
    // ─────────────────────────────────────
    fun getBookmarks(bookId: String): StateFlow<List<cc.namekuji.tumugi.data.Bookmark>> {
        return repository.getBookmarks(bookId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    }

    fun addBookmark(note: String) {
        val currentBook = _book.value ?: return
        viewModelScope.launch {
            val bookmark = cc.namekuji.tumugi.data.Bookmark(
                id = java.util.UUID.randomUUID().toString(),
                bookId = currentBook.id,
                chapterIndex = currentBook.currentChapterIndex,
                scrollPosition = currentBook.scrollPosition,
                selectedText = "",
                note = note,
                isHighlight = false
            )
            repository.insertBookmark(bookmark)
        }
    }

    fun addHighlight(selectedText: String, note: String, colorHex: String = "#FFEB3B") {
        val currentBook = _book.value ?: return
        viewModelScope.launch {
            val bookmark = cc.namekuji.tumugi.data.Bookmark(
                id = java.util.UUID.randomUUID().toString(),
                bookId = currentBook.id,
                chapterIndex = currentBook.currentChapterIndex,
                scrollPosition = currentBook.scrollPosition,
                selectedText = selectedText,
                note = note,
                colorHex = colorHex,
                isHighlight = true
            )
            repository.insertBookmark(bookmark)
        }
    }

    fun addMemoBookmark(selectedText: String, note: String) {
        val currentBook = _book.value ?: return
        viewModelScope.launch {
            val bookmark = cc.namekuji.tumugi.data.Bookmark(
                id = java.util.UUID.randomUUID().toString(),
                bookId = currentBook.id,
                chapterIndex = currentBook.currentChapterIndex,
                scrollPosition = currentBook.scrollPosition,
                selectedText = selectedText,
                note = note,
                isHighlight = false
            )
            repository.insertBookmark(bookmark)
        }
    }

    fun deleteBookmark(bookmark: cc.namekuji.tumugi.data.Bookmark) {
        viewModelScope.launch {
            repository.deleteBookmark(bookmark)
        }
    }

    override fun onCleared() {
        super.onCleared()
        ttsManager.shutdown()
    }
}
