package cc.namekuji.tumugi

import cc.namekuji.tumugi.data.*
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
}
