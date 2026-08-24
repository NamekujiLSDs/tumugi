package cc.namekuji.tumugi.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

enum class BookFormat {
    EPUB, CBZ
}

enum class ReadStatus {
    UNREAD, READING, COMPLETED
}

@Entity(tableName = "books")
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
    val addedAt: Long = System.currentTimeMillis()
) {
    fun getChapterProgress(chapterIndex: Int): Float? {
        if (chapterProgressJson.isBlank() || chapterProgressJson == "{}") return null
        return try {
            val key = "\"$chapterIndex\":"
            val idx = chapterProgressJson.indexOf(key)
            if (idx != -1) {
                val start = idx + key.length
                var end = start
                while (end < chapterProgressJson.length && (chapterProgressJson[end].isDigit() || chapterProgressJson[end] == '.' || chapterProgressJson[end] == '-')) {
                    end++
                }
                chapterProgressJson.substring(start, end).trim().toFloatOrNull()
            } else null
        } catch (_: Exception) {
            null
        }
    }
}

class Converters {
    @TypeConverter
    fun toBookFormat(value: String) = BookFormat.valueOf(value)

    @TypeConverter
    fun fromBookFormat(value: BookFormat) = value.name

    @TypeConverter
    fun toReadStatus(value: String) = ReadStatus.valueOf(value)

    @TypeConverter
    fun fromReadStatus(value: ReadStatus) = value.name
}
