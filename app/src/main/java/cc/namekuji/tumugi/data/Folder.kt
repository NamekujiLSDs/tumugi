package cc.namekuji.tumugi.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "folders",
    indices = [Index(value = ["parentFolderId"])]
)
data class Folder(
    @PrimaryKey val id: String,
    val name: String,
    val parentFolderId: String? = null
)
