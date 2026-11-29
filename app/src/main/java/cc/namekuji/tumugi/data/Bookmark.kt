package cc.namekuji.tumugi.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["bookId"])]
)
data class Bookmark(
    @PrimaryKey val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val scrollPosition: Float,
    val selectedText: String,
    val note: String,
    val createdAt: Long = System.currentTimeMillis(),
    val colorHex: String = "#FFEB3B",
    val isHighlight: Boolean = false
)
