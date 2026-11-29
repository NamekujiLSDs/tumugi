package cc.namekuji.tumugi.model

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

data class CbzBookInfo(
    val title: String,
    val imagePaths: List<String>,
    val coverImagePath: String? = null,
    val author: String? = null,
    val publisher: String? = null,
    val description: String? = null,
    val seriesTitle: String? = null,
    val seriesNumber: Float? = null
)

object CbzParser {
    private const val TAG = "CbzParser"
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    private val EXT_SANITIZE_REGEX = Regex("[^a-z0-9]")
    private val pageCacheLock = Any()

    fun extractCover(context: Context, bookId: String, filePath: String): String? {
        val coverFile = File(context.filesDir, "covers/$bookId.jpg")
        if (coverFile.exists() && coverFile.length() > 0) {
            return coverFile.absolutePath
        }
        return runCatching {
            val file = File(filePath)
            if (!file.exists()) return null
            ZipFile(filePath).use { zipFile ->
                extractCoverFromZip(context, bookId, zipFile)
            }
        }.onFailure { e ->
            Log.e(TAG, "Error extracting cover for $bookId: ${e.message}", e)
        }.getOrNull()
    }

    private fun extractCoverFromZip(context: Context, bookId: String, zipFile: ZipFile): String? {
        val coverFile = File(context.filesDir, "covers/$bookId.jpg")
        if (coverFile.exists() && coverFile.length() > 0) {
            return coverFile.absolutePath
        }
        val validEntries = collectImageEntries(zipFile)
        if (validEntries.isEmpty()) return null
        coverFile.parentFile?.mkdirs()
        val tempFile = File(coverFile.parentFile, "$bookId.jpg.tmp")
        zipFile.getInputStream(validEntries.first()).use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output)
            }
        }
        if (tempFile.length() > 0 && (tempFile.renameTo(coverFile) || tempFile.copyTo(coverFile, overwrite = true).let { tempFile.delete(); true })) {
            return coverFile.absolutePath
        }
        tempFile.delete()
        return null
    }

    fun parse(context: Context, bookId: String, filePath: String, originalTitle: String? = null): CbzBookInfo {
        val file = File(filePath)
        var title = originalTitle ?: file.nameWithoutExtension
        var author: String? = null
        var publisher: String? = null
        var description: String? = null
        var seriesTitle: String? = null
        var seriesNumber: Float? = null
        var coverPath: String? = null
        val imagePaths = mutableListOf<String>()

        try {
            ZipFile(filePath).use { zipFile ->
                val comicInfoEntry = zipFile.getEntry("ComicInfo.xml") ?: run {
                    var found: ZipEntry? = null
                    val entries = zipFile.entries()
                    while (entries.hasMoreElements()) {
                        val next = entries.nextElement()
                        if (next.name.equals("ComicInfo.xml", ignoreCase = true)) {
                            found = next
                            break
                        }
                    }
                    found
                }

                if (comicInfoEntry != null) {
                    try {
                        val factory = createSecureDocumentBuilderFactory(namespaceAware = false)
                        val doc = zipFile.getInputStream(comicInfoEntry).use { input ->
                            factory.newDocumentBuilder().parse(input)
                        }

                        val seriesNodes = doc.getElementsByTagName("Series")
                        if (seriesNodes.length > 0) seriesTitle = seriesNodes.item(0).textContent.trim()

                        val numNodes = doc.getElementsByTagName("Number")
                        if (numNodes.length > 0) seriesNumber = numNodes.item(0).textContent.trim().toFloatOrNull()

                        val titleNodes = doc.getElementsByTagName("Title")
                        if (titleNodes.length > 0 && titleNodes.item(0).textContent.isNotBlank()) {
                            title = titleNodes.item(0).textContent.trim()
                        }

                        val writerNodes = doc.getElementsByTagName("Writer")
                        if (writerNodes.length > 0) author = writerNodes.item(0).textContent.trim()

                        val summaryNodes = doc.getElementsByTagName("Summary")
                        if (summaryNodes.length > 0) description = summaryNodes.item(0).textContent.trim()

                        val publisherNodes = doc.getElementsByTagName("Publisher")
                        if (publisherNodes.length > 0) publisher = publisherNodes.item(0).textContent.trim()
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to parse ComicInfo.xml for $bookId", e)
                    }
                }

                val validEntries = collectImageEntries(zipFile)
                for (entry in validEntries) {
                    imagePaths.add("cbzip://${file.absolutePath}/${entry.name}")
                }

                if (validEntries.isNotEmpty()) {
                    coverPath = extractCoverFromZip(context, bookId, zipFile)
                }
            }
            Log.d(TAG, "Parsed CBZ with ${imagePaths.size} virtual page URIs for book $bookId")
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing CBZ: ${e.message}", e)
        }

        return CbzBookInfo(title, imagePaths, coverPath, author, publisher, description, seriesTitle, seriesNumber)
    }

    private fun collectImageEntries(zipFile: ZipFile): List<ZipEntry> {
        val validEntries = mutableListOf<ZipEntry>()
        val entries = zipFile.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (!entry.isDirectory) {
                val ext = File(entry.name).extension.lowercase()
                if (IMAGE_EXTENSIONS.contains(ext)) {
                    validEntries.add(entry)
                }
            }
        }
        validEntries.sortWith { a, b -> naturalCompare(a.name, b.name) }
        return validEntries
    }

    fun getPageFile(context: Context, virtualPath: String): File? {
        if (!virtualPath.startsWith("cbzip://")) {
            val direct = File(virtualPath)
            return if (direct.exists() && direct.isFile) direct else null
        }
        try {
            val (zipPath, entryName) = parseVirtualPath(virtualPath) ?: return null
            if (zipPath.isBlank() || entryName.isBlank()) return null

            // パストラバーサル防止
            val segments = entryName.replace('\\', '/').split('/')
            if (segments.any { it == ".." }) return null

            val zipFileObj = File(zipPath)
            if (!zipFileObj.exists()) return null

            val cacheDir = File(context.cacheDir, "cbz_temp")
            val rawExt = File(entryName).extension.lowercase().replace(EXT_SANITIZE_REGEX, "")
            val ext = if (rawExt.isNotEmpty()) rawExt else "img"
            val cacheKey = sha256Prefix("${virtualPath}_${zipFileObj.lastModified()}_${zipFileObj.length()}")
            val tempFile = File(cacheDir, "$cacheKey.$ext")

            // キャッシュヒット時はZipFileを開かず即返却
            synchronized(pageCacheLock) {
                if (tempFile.exists() && tempFile.length() > 0) {
                    tempFile.setLastModified(System.currentTimeMillis())
                    return tempFile
                }
            }

            ZipFile(zipFileObj).use { zipFile ->
                val entry = zipFile.getEntry(entryName) ?: run {
                    var found: ZipEntry? = null
                    val entries = zipFile.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        if (e.name.replace('\\', '/').equals(entryName, ignoreCase = true)) {
                            found = e
                            break
                        }
                    }
                    found
                } ?: return null

                synchronized(pageCacheLock) {
                    if (tempFile.exists() && tempFile.length() > 0 &&
                        (entry.size <= 0 || tempFile.length() == entry.size)
                    ) {
                        tempFile.setLastModified(System.currentTimeMillis())
                        return tempFile
                    }

                    cacheDir.mkdirs()
                    val files = cacheDir.listFiles() ?: emptyArray()
                    if (files.size > 100) {
                        files.sortBy { it.lastModified() }
                        for (i in 0 until (files.size - 50)) {
                            files[i].delete()
                        }
                    }

                    val staging = File(cacheDir, "$cacheKey.$ext.tmp")
                    zipFile.getInputStream(entry).use { input ->
                        FileOutputStream(staging).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (!staging.renameTo(tempFile)) {
                        staging.copyTo(tempFile, overwrite = true)
                        staging.delete()
                    }
                    tempFile.setLastModified(System.currentTimeMillis())
                }
            }
            return tempFile
        } catch (e: Exception) {
            Log.e(TAG, "Error resolving CBZ page: ${e.message}", e)
            return null
        }
    }

    internal fun parseVirtualPath(virtualPath: String): Pair<String, String>? {
        if (!virtualPath.startsWith("cbzip://")) return null
        val cleanPath = virtualPath.substring(8)
        val normalizedPath = cleanPath.replace('\\', '/')
        val lower = normalizedPath.lowercase()

        val dotCbzIndex = lower.indexOf(".cbz/")
        if (dotCbzIndex != -1) {
            return cleanPath.substring(0, dotCbzIndex + 4) to normalizedPath.substring(dotCbzIndex + 5)
        }
        val dotZipIndex = lower.indexOf(".zip/")
        if (dotZipIndex != -1) {
            return cleanPath.substring(0, dotZipIndex + 4) to normalizedPath.substring(dotZipIndex + 5)
        }

        for (i in normalizedPath.indices) {
            if (i + 1 < normalizedPath.length && normalizedPath[i + 1] == '/') {
                val testPath = cleanPath.substring(0, i + 1)
                if (testPath.lowercase().endsWith(".cbz") ||
                    testPath.lowercase().endsWith(".zip") ||
                    File(testPath).isFile
                ) {
                    return testPath to normalizedPath.substring(i + 2)
                }
            }
        }
        return null
    }

    /** 数字列の数値比較を含む自然順比較（例: 2.jpg < 10.jpg）。 */
    internal fun naturalCompare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        while (ia < a.length && ib < b.length) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                var ea = ia
                while (ea < a.length && a[ea].isDigit()) ea++
                var eb = ib
                while (eb < b.length && b[eb].isDigit()) eb++

                val sa = a.substring(ia, ea).trimStart('0')
                val sb = b.substring(ib, eb).trimStart('0')
                if (sa.length != sb.length) return sa.length.compareTo(sb.length)
                val cmp = sa.compareTo(sb)
                if (cmp != 0) return cmp
                // 数値が等しい場合はゼロ埋め長で決定的に並べる
                val lenCmp = (ea - ia).compareTo(eb - ib)
                if (lenCmp != 0) return lenCmp
                ia = ea
                ib = eb
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        return a.length.compareTo(b.length)
    }

    private fun sha256Prefix(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.take(12).joinToString("") { "%02x".format(it) }
    }

    fun clearCache(context: Context, bookId: String) {
        val destDir = File(context.cacheDir, "books/$bookId")
        if (destDir.exists()) {
            destDir.deleteRecursively()
        }
    }

    fun clearAllCaches(context: Context) {
        val baseDir = File(context.cacheDir, "books")
        if (baseDir.exists()) {
            baseDir.deleteRecursively()
        }
        synchronized(pageCacheLock) {
            val cbzTemp = File(context.cacheDir, "cbz_temp")
            if (cbzTemp.exists()) {
                cbzTemp.deleteRecursively()
            }
        }
    }
}
