package cc.namekuji.tumugi

import cc.namekuji.tumugi.model.EpubChapter
import cc.namekuji.tumugi.sync.ProgressSync
import cc.namekuji.tumugi.sync.RemoteProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** sync/ProgressSync.kt の、通信を使わない部分（キー作り・話の合わせ方・PROPFIND の読み取り）。 */
class ProgressSyncTest {

    private fun remote(index: Int, href: String?, title: String?, scroll: Float = 0.4f) =
        RemoteProgress(updatedAt = 1L, chapterIndex = index, chapterHref = href, chapterTitle = title, scroll = scroll, status = "READING")

    // narou-downloader の EPUB と同じ並び（作品情報 + 話ごとの episode_NNNN.xhtml）
    private val chapters = listOf(
        EpubChapter("作品情報", "text/title.xhtml"),
        EpubChapter("プロローグ", "text/episode_0001.xhtml"),
        EpubChapter("出会い", "text/episode_0002.xhtml"),
        EpubChapter("旅立ち", "text/episode_0003.xhtml")
    )

    @Test
    fun buildKeyUsesNovelIdOrTitleHash() {
        assertEquals("NAROU_n1234ab", ProgressSync.buildKey("NAROU_n1234ab", "題", "著者"))
        // ファイル名に使えない文字は置き換える
        assertEquals("A_B_C", ProgressSync.buildKey("A/B C", "題", "著者"))
        val hashed = ProgressSync.buildKey(null, " 題 ", "著者")
        assertTrue(hashed.startsWith("t_"))
        assertEquals(hashed, ProgressSync.buildKey(null, "題", "著者 "))
    }

    @Test
    fun resolveChapterByHrefAndTitle() {
        assertEquals(2 to 0.4f, ProgressSync.resolveChapter(chapters, remote(2, "text/episode_0002.xhtml", "出会い")))
    }

    @Test
    fun resolveChapterFollowsTitleWhenNumbersShift() {
        // 相手の端末では「出会い」が 3 話目（episode_0003）だった。手元では話が消えて 2 話目
        assertEquals(2 to 0.4f, ProgressSync.resolveChapter(chapters, remote(3, "text/episode_0003.xhtml", "出会い")))
    }

    @Test
    fun resolveChapterKeepsHrefWhenTitleWasEdited() {
        assertEquals(3 to 0.4f, ProgressSync.resolveChapter(chapters, remote(3, "text/episode_0003.xhtml", "旅立ち（改稿）")))
    }

    @Test
    fun resolveChapterPastLocalEndIsNull() {
        // 相手の端末の方が新しい版で、手元に無い話まで読まれている
        assertNull(ProgressSync.resolveChapter(chapters, remote(5, "text/episode_0005.xhtml", "決戦")))
    }

    @Test
    fun resolveChapterByIndexForCbz() {
        val pages = List(10) { EpubChapter("", "") }
        assertEquals(7 to 0f, ProgressSync.resolveChapter(pages, remote(7, null, null, scroll = 0f)))
        assertNull(ProgressSync.resolveChapter(pages, remote(12, null, null)))
    }

    @Test
    fun parsePropfindReadsJsonFilesAndEtags() {
        // Nextcloud の PROPFIND（Depth: 1）応答の形。フォルダ自身と .json 以外は除く
        val xml = """
            <?xml version="1.0"?>
            <d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns">
              <d:response><d:href>/remote.php/dav/files/u/tumugi/</d:href>
                <d:propstat><d:prop><d:getetag>"dir"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
              <d:response><d:href>/remote.php/dav/files/u/tumugi/NAROU_n1234ab.json</d:href>
                <d:propstat><d:prop><d:getetag>"abc"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
              <d:response><d:href>/remote.php/dav/files/u/tumugi/t_%E9%A1%8C.json</d:href>
                <d:propstat><d:prop><d:getetag>"def"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
              <d:response><d:href>/remote.php/dav/files/u/tumugi/memo.txt</d:href>
                <d:propstat><d:prop><d:getetag>"x"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
            </d:multistatus>
        """.trimIndent()
        val result = ProgressSync.parsePropfind(xml.byteInputStream())
        assertEquals(mapOf("NAROU_n1234ab" to "\"abc\"", "t_題" to "\"def\""), result)
    }
}
