package cc.namekuji.tumugi.util

import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.Book
import cc.namekuji.tumugi.data.Bookmark
import cc.namekuji.tumugi.data.Folder

/**
 * バックアップ・リストア用データ構造体
 * アプリ設定、フォルダ階層、書籍メタデータ（読書進捗・文字数・履歴含む）、しおり・メモを保持。
 */
data class BackupData(
    val version: Int = 21,
    val exportedAt: Long = System.currentTimeMillis(),
    val appSettings: AppSettings? = null,
    val folders: List<Folder> = emptyList(),
    val books: List<Book> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList()
)
