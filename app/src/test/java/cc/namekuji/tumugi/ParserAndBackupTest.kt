package cc.namekuji.tumugi

import cc.namekuji.tumugi.data.*
import cc.namekuji.tumugi.ui.theme.isColorLight
import cc.namekuji.tumugi.util.BackupData
import com.google.gson.GsonBuilder
import org.junit.Assert.*
import org.junit.Test

class ParserAndBackupTest {

    @Test
    fun testBookProgressJson() {
        val book = Book(
            id = "test-book-1",
            folderId = null,
            title = "Test Book",
            author = "Author Name",
            filePath = "/path/to/book.epub",
            formatType = BookFormat.EPUB,
            totalChapters = 10,
            currentChapterIndex = 2,
            scrollPosition = 0.5f,
            chapterProgressJson = """{"0":1.0,"1":0.8,"2":0.5}"""
        )

        assertEquals(1.0f, book.getChapterProgress(0) ?: 0f, 0.001f)
        assertEquals(0.8f, book.getChapterProgress(1) ?: 0f, 0.001f)
        assertEquals(0.5f, book.getChapterProgress(2) ?: 0f, 0.001f)
        assertNull(book.getChapterProgress(3))
    }

    @Test
    fun testBackupJsonSerialization() {
        val gson = GsonBuilder().setPrettyPrinting().create()
        val settings = AppSettings(
            themeMode = ThemeMode.DARK,
            enableDynamicColor = true,
            isOledPureBlack = true,
            bookshelfGridColumns = 4,
            ttsSpeed = 1.2f
        )
        val books = listOf(
            Book(
                id = "b1",
                folderId = "f1",
                title = "Sample Novel",
                author = "Author A",
                filePath = "/path/novel.epub",
                formatType = BookFormat.EPUB,
                totalChapters = 5,
                seriesTitle = "My Series",
                seriesNumber = 1.0f
            )
        )
        val folders = listOf(
            Folder(id = "f1", name = "Fantasy", parentFolderId = null)
        )
        val bookmarks = listOf(
            Bookmark(
                id = "bm1",
                bookId = "b1",
                chapterIndex = 0,
                scrollPosition = 0.2f,
                selectedText = "Important quote",
                note = "Memo note",
                colorHex = "#4CAF50",
                isHighlight = true
            )
        )

        val backup = BackupData(
            version = 20,
            exportedAt = System.currentTimeMillis(),
            appSettings = settings,
            folders = folders,
            books = books,
            bookmarks = bookmarks
        )

        val json = gson.toJson(backup)
        assertNotNull(json)
        assertTrue(json.contains("Sample Novel"))
        assertTrue(json.contains("Important quote"))
        assertTrue(json.contains("#4CAF50"))

        val restored = gson.fromJson(json, BackupData::class.java)
        assertEquals(20, restored.version)
        assertEquals(1, restored.books.size)
        assertEquals("Sample Novel", restored.books[0].title)
        assertEquals("My Series", restored.books[0].seriesTitle)
        assertEquals(1.0f, restored.books[0].seriesNumber ?: 0f, 0.001f)
        assertEquals(1, restored.bookmarks.size)
        assertTrue(restored.bookmarks[0].isHighlight)
        assertEquals("#4CAF50", restored.bookmarks[0].colorHex)
        assertEquals(4, restored.appSettings?.bookshelfGridColumns)
    }

    @Test
    fun testBookUpdateWithNewChapters() {
        // 既存の読了済み本
        val originalBook = Book(
            id = "book-update-test",
            folderId = null,
            title = "Web Novel Vol 1",
            author = "Writer",
            filePath = "/path/novel.epub",
            formatType = BookFormat.EPUB,
            totalChapters = 10,
            currentChapterIndex = 9,
            scrollPosition = 1.0f,
            readStatus = ReadStatus.COMPLETED,
            fileSize = 1024L
        )

        // 裏でEPUBが更新されて話数が15話に増加、ファイルサイズが2048Lになったシナリオ
        val newTotalChapters = 15
        val newFileSize = 2048L

        val updatedReadStatus = if (originalBook.readStatus == ReadStatus.COMPLETED && newTotalChapters > originalBook.totalChapters) {
            ReadStatus.READING
        } else {
            originalBook.readStatus
        }

        val updatedBook = originalBook.copy(
            totalChapters = newTotalChapters,
            fileSize = newFileSize,
            readStatus = updatedReadStatus
        )

        assertEquals(15, updatedBook.totalChapters)
        assertEquals(2048L, updatedBook.fileSize)
        assertEquals(ReadStatus.READING, updatedBook.readStatus)
        assertEquals(9, updatedBook.currentChapterIndex) // 読書位置は維持
    }

    @Test
    fun testDeduplicateBookSelection() {
        // 同一タイトルの小説が3冊重複して存在しているシナリオ（実機で発生したケース）
        val bookReading = Book(
            id = "book-master",
            folderId = null,
            title = "異世界詐欺師のなんちゃって経営術",
            author = "宮地拓海",
            filePath = "/data/user/0/cc.namekuji.tumugi/files/books/master.epub",
            formatType = BookFormat.EPUB,
            totalChapters = 846,
            currentChapterIndex = 20,
            scrollPosition = 0.5f,
            readStatus = ReadStatus.READING,
            lastReadAt = 100000L,
            sourceUri = "content://com.android.externalstorage.documents/document/primary%3ADocuments%2Fnovel.epub"
        )
        val bookUnread1 = Book(
            id = "book-dup1",
            folderId = null,
            title = "異世界詐欺師のなんちゃって経営術",
            author = "宮地拓海",
            filePath = "/data/user/0/cc.namekuji.tumugi/files/books/dup1.epub",
            formatType = BookFormat.EPUB,
            totalChapters = 846,
            currentChapterIndex = 0,
            scrollPosition = 0f,
            readStatus = ReadStatus.UNREAD,
            lastReadAt = 0L,
            sourceUri = null
        )
        val bookUnread2 = Book(
            id = "book-dup2",
            folderId = null,
            title = "異世界詐欺師のなんちゃって経営術",
            author = "宮地拓海",
            filePath = "/data/user/0/cc.namekuji.tumugi/files/books/dup2.epub",
            formatType = BookFormat.EPUB,
            totalChapters = 846,
            currentChapterIndex = 0,
            scrollPosition = 0f,
            readStatus = ReadStatus.UNREAD,
            lastReadAt = 0L,
            sourceUri = null
        )

        val duplicates = listOf(bookUnread1, bookReading, bookUnread2)

        // 優先度ソートで最も進んでいる読書中レコードが先頭（マスター）になること
        val sorted = duplicates.sortedWith(
            compareByDescending<Book> { it.lastReadAt }
                .thenByDescending { it.currentChapterIndex }
                .thenByDescending { it.scrollPosition }
                .thenByDescending { if (it.isFavorite) 1 else 0 }
                .thenByDescending { if (it.sourceUri != null) 1 else 0 }
        )

        val master = sorted.first()
        assertEquals("book-master", master.id)
        assertEquals(20, master.currentChapterIndex)
        assertEquals(ReadStatus.READING, master.readStatus)
        assertEquals(2, sorted.drop(1).size)
    }

    @Test
    fun testStatusBarLuminanceCalculation() {
        // 黒背景（OLED/夜間）-> 白アイコン (isColorLight == false)
        val blackColor = androidx.compose.ui.graphics.Color(0xFF000000)
        assertFalse(isColorLight(blackColor))

        // ダークグレー背景 -> 白アイコン (isColorLight == false)
        val darkColor = androidx.compose.ui.graphics.Color(0xFF1C1C1E)
        assertFalse(isColorLight(darkColor))

        // 白背景（ライトテーマ）-> 黒アイコン (isColorLight == true)
        val whiteColor = androidx.compose.ui.graphics.Color(0xFFFFFFFF)
        assertTrue(isColorLight(whiteColor))

        // 明るいセピア背景 -> 黒アイコン (isColorLight == true)
        val sepiaColor = androidx.compose.ui.graphics.Color(0xFFFBF0D9)
        assertTrue(isColorLight(sepiaColor))
    }
}


