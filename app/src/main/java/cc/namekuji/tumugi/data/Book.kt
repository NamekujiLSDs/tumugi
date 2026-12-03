package cc.namekuji.tumugi.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

private val CHAPTER_PROGRESS_ENTRY_REGEX = Regex(
    "\"(\\d+)\"\\s*:\\s*([-+]?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?)"
)

enum class BookFormat {
    EPUB, CBZ
}

enum class ReadStatus {
    UNREAD, READING, COMPLETED
}

@Entity(
    tableName = "books",
    indices = [
        Index(value = ["folderId"]),
        Index(value = ["sourceUri"]),
        Index(value = ["lastReadAt"])
    ]
)
data class Book(
    @PrimaryKey val id: String,
    val folderId: String?,
    val title: String,
    val author: String,
    val filePath: String,
    val formatType: BookFormat,
    val totalChapters: Int,
    val currentChapterIndex: Int = 0,
    val scrollPosition: Float = 0f,
    val readStatus: ReadStatus = ReadStatus.UNREAD,
    val lastReadAt: Long = 0L,
    val finishedAt: Long? = null,
    val sourceUri: String? = null,
    val coverImagePath: String? = null,
    val encoding: String? = null,
    val directionOverride: String? = null,
    val tags: String = "",
    val isFavorite: Boolean = false,
    val chapterProgressJson: String = "{}",
    val seriesTitle: String? = null,
    val seriesNumber: Float? = null,
    val publisher: String? = null,
    val description: String? = null,
    val fileSize: Long = 0L,
    val addedAt: Long = System.currentTimeMillis(),
    /** 端末間で同じ本を見分けるキー。WebDAV 上のファイル名になる（sync/ProgressSync.kt の buildKey）。 */
    val syncKey: String? = null
) {
    /**
     * 画面表示用の進捗率（0.0f〜1.0f）を返す。
     * 【設計意図】
     * 読了済みは100%、未章数（totalChapters <= 0）は0%に統一し、
     * 各画面でのゼロ除算や0..1範囲外クランプ漏れを防ぎます。
     */
    val progressFraction: Float
        get() = when {
            readStatus == ReadStatus.COMPLETED -> 1f
            totalChapters > 0 -> (currentChapterIndex.toFloat() / totalChapters.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    /** 画面表示用の進捗パーセント（0〜100）。 */
    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)

    /**
     * 章ごとのスクロール位置を JSON 文字列から安全に取得する。
     * 指数表記（例: 1.2E-4）や空白を含む JSON にも対応し、JVM単体テストでも動作する。
     */
    fun getChapterProgress(chapterIndex: Int): Float? {
        if (chapterProgressJson.isBlank() || chapterProgressJson == "{}") return null
        val targetKey = chapterIndex.toString()
        val match = CHAPTER_PROGRESS_ENTRY_REGEX.findAll(chapterProgressJson)
            .firstOrNull { it.groupValues[1] == targetKey }
            ?: return null
        return match.groupValues[2].toFloatOrNull()?.takeIf { it.isFinite() }
    }
}

class Converters {
    @TypeConverter
    fun toBookFormat(value: String): BookFormat =
        runCatching { BookFormat.valueOf(value) }.getOrDefault(BookFormat.EPUB)

    @TypeConverter
    fun fromBookFormat(value: BookFormat) = value.name

    @TypeConverter
    fun toReadStatus(value: String): ReadStatus =
        runCatching { ReadStatus.valueOf(value) }.getOrDefault(ReadStatus.UNREAD)

    @TypeConverter
    fun fromReadStatus(value: ReadStatus) = value.name
}
