package cc.namekuji.tumugi.ui.reader

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.Book
import cc.namekuji.tumugi.data.BookFormat
import cc.namekuji.tumugi.data.BookRepository
import cc.namekuji.tumugi.data.Bookmark
import cc.namekuji.tumugi.data.ReadStatus
import cc.namekuji.tumugi.model.CbzBookInfo
import cc.namekuji.tumugi.model.CbzParser
import cc.namekuji.tumugi.model.EpubBookInfo
import cc.namekuji.tumugi.model.EpubParser
import cc.namekuji.tumugi.util.TtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ReaderViewModel(
    private val context: Context,
    private val repository: BookRepository,
    private val appScope: CoroutineScope
) : ViewModel() {

    companion object {
        private val HTML_TAG_REGEX = Regex("<[^>]*>")
        private const val IDLE_TIMEOUT_MS = 120_000L
        private const val PROGRESS_SAVE_DEBOUNCE_MS = 400L
    }

    private val _book = MutableStateFlow<Book?>(null)
    val book: StateFlow<Book?> = _book.asStateFlow()

    private val _epubInfo = MutableStateFlow<EpubBookInfo?>(null)
    val epubInfo: StateFlow<EpubBookInfo?> = _epubInfo.asStateFlow()

    private val _cbzInfo = MutableStateFlow<CbzBookInfo?>(null)
    val cbzInfo: StateFlow<CbzBookInfo?> = _cbzInfo.asStateFlow()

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

    private val _isForeground = MutableStateFlow(true)
    val isForeground: StateFlow<Boolean> = _isForeground.asStateFlow()

    // 読書時間統計トラッキング用ステート（SystemClock.elapsedRealtime ベースで壁時計ズレを防止）
    @Volatile
    private var lastActiveTime = 0L
    @Volatile
    private var lastUserInteractionTime = SystemClock.elapsedRealtime()
    @Volatile
    private var isReadingActive = false
    private var trackerJob: Job? = null
    private val countedChapters = mutableSetOf<Int>()

    private var progressSaveJob: Job? = null
    @Volatile
    private var pendingProgress: Triple<String, Int, Float>? = null

    private var ttsInitialized = false
    private val ttsManager: TtsManager by lazy {
        ttsInitialized = true
        TtsManager(context)
    }

    /**
     * ユーザー操作（タップ・スクロール・ページめくり・音量キー・メニュー操作等）を記録し、
     * アイドル判定タイマーをリセットする。
     */
    fun recordUserInteraction() {
        lastUserInteractionTime = SystemClock.elapsedRealtime()
    }

    /**
     * 画面が非表示になった際にトラッカーを一時停止し、未保存の進捗を即時フラッシュする。
     */
    fun pauseReadingTracker() {
        _isForeground.value = false
        isReadingActive = false
        trackerJob?.cancel()
        trackerJob = null
        lastActiveTime = 0L
        flushPendingProgress()
    }

    /**
     * 画面がフォアグラウンド復帰した際にトラッカーを再開する。
     */
    fun resumeReadingTracker() {
        _isForeground.value = true
        val now = SystemClock.elapsedRealtime()
        isReadingActive = true
        lastActiveTime = now
        lastUserInteractionTime = now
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
     * 指定された書籍を開き、フォーマット（EPUB / CBZ）に応じた初期表示を行う。
     */
    fun loadBook(bookId: String) {
        viewModelScope.launch {
            val rawBook = repository.getBookById(bookId) ?: return@launch
            val internalFile = File(rawBook.filePath)
            val bookData = if (internalFile.exists()) {
                rawBook
            } else {
                withContext(Dispatchers.IO) {
                    repository.syncBookFromSource(rawBook) ?: rawBook
                }
            }
            _book.value = bookData
            countedChapters.clear()

            if (isReadingActive && trackerJob == null) {
                startReadingTracker()
            }

            withContext(Dispatchers.IO) {
                when (bookData.formatType) {
                    BookFormat.EPUB -> {
                        val info = EpubParser.parse(bookData.filePath)
                        _epubInfo.value = info
                        if (info.chapters.isNotEmpty() && info.chapters.size != bookData.totalChapters) {
                            val updatedBook = bookData.copy(totalChapters = info.chapters.size)
                            _book.update { current ->
                                current?.copy(totalChapters = info.chapters.size) ?: updatedBook
                            }
                            appScope.launch(Dispatchers.IO) {
                                repository.updateBook(updatedBook)
                            }
                        }
                        val savedProgress = bookData.getChapterProgress(bookData.currentChapterIndex) ?: bookData.scrollPosition
                        loadEpubChapter(bookData.currentChapterIndex, savedProgress)

                        if (internalFile.exists() && bookData.sourceUri != null) {
                            val synced = repository.syncBookFromSource(bookData)
                            if (synced != null && synced.totalChapters != bookData.totalChapters) {
                                val reloadedInfo = EpubParser.parse(synced.filePath)
                                _epubInfo.value = reloadedInfo
                                // 進行中の読書位置を上書きしないようメタデータのみマージ
                                _book.update { current ->
                                    current?.copy(
                                        totalChapters = synced.totalChapters,
                                        title = synced.title,
                                        author = synced.author,
                                        fileSize = synced.fileSize
                                    ) ?: synced
                                }
                            }
                        }
                    }
                    BookFormat.CBZ -> {
                        val info = CbzParser.parse(context, bookData.id, bookData.filePath, bookData.title)
                        _cbzInfo.value = info
                        if (info.imagePaths.isNotEmpty() && info.imagePaths.size != bookData.totalChapters) {
                            val updatedBook = bookData.copy(totalChapters = info.imagePaths.size)
                            _book.update { current ->
                                current?.copy(totalChapters = info.imagePaths.size) ?: updatedBook
                            }
                            appScope.launch(Dispatchers.IO) {
                                repository.updateBook(updatedBook)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 10秒周期で読書時間を記録する定期タスクを開始する。
     * 2分間無操作（TTS再生中を除く）の場合は加算をスキップする。
     */
    private fun startReadingTracker() {
        trackerJob?.cancel()
        val now = SystemClock.elapsedRealtime()
        if (lastActiveTime == 0L) lastActiveTime = now
        isReadingActive = true
        trackerJob = viewModelScope.launch {
            while (isActive) {
                delay(10_000L)
                if (isReadingActive) {
                    val tickNow = SystemClock.elapsedRealtime()
                    val isTtsActive = ttsInitialized && ttsManager.isPlaying.value
                    val isIdle = !isTtsActive && (tickNow - lastUserInteractionTime) > IDLE_TIMEOUT_MS
                    if (!isIdle) {
                        updateSessionTime(0L)
                    } else {
                        lastActiveTime = tickNow
                    }
                }
            }
        }
    }

    /**
     * 前回のタイムスタンプからの経過時間(秒)および読書文字数を集計リポジトリに保存する。
     * 【設計意図】
     * スリープ復帰時に巨大な秒数が加算されるのを防ぐため、1回あたりの最大加算秒数を15秒（通常10秒）にクランプします。
     */
    fun updateSessionTime(charactersCount: Long) {
        val now = SystemClock.elapsedRealtime()
        val delta = if (lastActiveTime > 0L && isReadingActive) {
            val rawDelta = (now - lastActiveTime) / 1000L
            when {
                rawDelta <= 0L -> 0L
                rawDelta > 15L -> 10L
                else -> rawDelta
            }
        } else {
            0L
        }
        lastActiveTime = now
        if (delta > 0L || charactersCount > 0L) {
            appScope.launch {
                repository.incrementReadingStats(delta, charactersCount)
            }
        }
    }

    fun loadEpubChapter(chapterIndex: Int, initialScrollPos: Float? = null) {
        val currentBook = _book.value ?: return
        val info = _epubInfo.value ?: return
        if (chapterIndex !in info.chapters.indices) return

        recordUserInteraction()
        flushPendingProgress()

        viewModelScope.launch(Dispatchers.IO) {
            val chapter = info.chapters[chapterIndex]
            val content = EpubParser.getChapterContent(currentBook.filePath, info.opfFolder, chapter.href, currentBook.encoding)
            val savedProgress = currentBook.getChapterProgress(chapterIndex)
            val targetScrollPos = initialScrollPos
                ?: savedProgress
                ?: if (chapterIndex < currentBook.currentChapterIndex) 1.0f else 0f

            _currentChapterScrollPos.value = targetScrollPos
            _currentChapterContent.value = content

            // 同一セッションで同じ章を再開した際の文字数二重加算を防止
            val charCount = if (countedChapters.add(chapterIndex)) {
                content.replace(HTML_TAG_REGEX, "").length.toLong()
            } else {
                0L
            }
            updateSessionTime(charCount)
            persistProgressImmediate(currentBook.id, chapterIndex, targetScrollPos)
        }
    }

    /**
     * スクロール・ページ進捗をメモリ上のUI状態へ即時反映し、DB保存はデバウンスして負荷を軽減する。
     */
    fun updateProgress(chapterIndex: Int, scrollPos: Float) {
        val currentBook = _book.value ?: return
        val clampedScroll = scrollPos.coerceIn(0f, 1f)
        val status = computeReadStatus(currentBook, chapterIndex, clampedScroll)

        _book.update { latest ->
            val target = latest ?: return@update null
            val json = runCatching { JSONObject(target.chapterProgressJson) }.getOrElse { JSONObject() }
            json.put(chapterIndex.toString(), clampedScroll.toDouble())
            target.copy(
                currentChapterIndex = chapterIndex,
                scrollPosition = clampedScroll,
                readStatus = status,
                chapterProgressJson = json.toString()
            )
        }

        pendingProgress = Triple(currentBook.id, chapterIndex, clampedScroll)
        progressSaveJob?.cancel()
        progressSaveJob = appScope.launch {
            delay(PROGRESS_SAVE_DEBOUNCE_MS)
            val snap = pendingProgress ?: return@launch
            pendingProgress = null
            val latestBook = _book.value ?: currentBook
            val finalStatus = computeReadStatus(latestBook, snap.second, snap.third)
            repository.updateProgress(snap.first, snap.second, snap.third, finalStatus)
        }
    }

    private suspend fun persistProgressImmediate(bookId: String, chapterIndex: Int, scrollPos: Float) {
        val currentBook = _book.value ?: return
        val clampedScroll = scrollPos.coerceIn(0f, 1f)
        val status = computeReadStatus(currentBook, chapterIndex, clampedScroll)

        _book.update { latest ->
            val target = latest ?: return@update null
            val json = runCatching { JSONObject(target.chapterProgressJson) }.getOrElse { JSONObject() }
            json.put(chapterIndex.toString(), clampedScroll.toDouble())
            target.copy(
                currentChapterIndex = chapterIndex,
                scrollPosition = clampedScroll,
                readStatus = status,
                chapterProgressJson = json.toString()
            )
        }
        pendingProgress = null
        progressSaveJob?.cancel()
        repository.updateProgress(bookId, chapterIndex, clampedScroll, status)
    }

    private fun flushPendingProgress() {
        val snap = pendingProgress ?: return
        pendingProgress = null
        progressSaveJob?.cancel()
        val latestBook = _book.value ?: return
        val status = computeReadStatus(latestBook, snap.second, snap.third)
        appScope.launch {
            repository.updateProgress(snap.first, snap.second, snap.third, status)
        }
    }

    private fun computeReadStatus(book: Book, chapterIndex: Int, scrollPos: Float): ReadStatus {
        val total = book.totalChapters
        val isCbz = book.formatType == BookFormat.CBZ
        return when {
            total > 0 && chapterIndex >= total - 1 && (isCbz || scrollPos >= 0.9f) -> ReadStatus.COMPLETED
            chapterIndex > 0 || scrollPos > 0.05f -> ReadStatus.READING
            else -> book.readStatus
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            repository.mutateAppSettings(transform)
        }
    }

    fun addBookmark(note: String = "") {
        val currentBook = _book.value ?: return
        viewModelScope.launch {
            val bookmark = Bookmark(
                id = UUID.randomUUID().toString(),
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

    override fun onCleared() {
        super.onCleared()
        flushPendingProgress()
        trackerJob?.cancel()
        if (ttsInitialized) {
            ttsManager.shutdown()
        }
    }
}
