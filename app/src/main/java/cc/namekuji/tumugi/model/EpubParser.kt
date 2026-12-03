package cc.namekuji.tumugi.model

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

data class EpubBookInfo(
    val title: String,
    val author: String,
    val opfFolder: String,
    val chapters: List<EpubChapter>,
    val coverImagePath: String? = null,
    val publisher: String? = null,
    val description: String? = null,
    val seriesTitle: String? = null,
    val seriesNumber: Float? = null,
    /** narou-downloader が OPF に書く novel:site と novel:id を "SITE_ID" にしたもの。無ければ null。 */
    val novelKey: String? = null
)

@Immutable
data class EpubChapter(
    val title: String,
    val href: String
)

internal fun createSecureDocumentBuilderFactory(namespaceAware: Boolean = false): DocumentBuilderFactory {
    return DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = namespaceAware
        isExpandEntityReferences = false
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
    }
}

object EpubParser {
    private const val TAG = "EpubParser"
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif")

    fun extractCover(
        context: Context,
        bookId: String,
        filePath: String,
        opfFolder: String,
        manifestMap: Map<String, String>
    ): String? {
        val coverFile = File(context.filesDir, "covers/$bookId.jpg")
        if (coverFile.exists() && coverFile.length() > 0) {
            return coverFile.absolutePath
        }
        val coverHref = findCoverHrefByName(manifestMap) ?: return null
        return runCatching {
            ZipFile(filePath).use { zipFile ->
                extractCoverFromZip(context, bookId, zipFile, opfFolder, coverHref)
            }
        }.onFailure { e ->
            Log.e(TAG, "Error extracting epub cover for $bookId: ${e.message}", e)
        }.getOrNull()
    }

    private fun findCoverHrefByName(manifestMap: Map<String, String>): String? {
        return manifestMap.entries.firstOrNull { (id, href) ->
            val ext = File(href.substringBefore('#')).extension.lowercase()
            IMAGE_EXTENSIONS.contains(ext) &&
                (id.contains("cover", ignoreCase = true) || href.contains("cover", ignoreCase = true))
        }?.value ?: manifestMap.values.firstOrNull { href ->
            val ext = File(href.substringBefore('#')).extension.lowercase()
            IMAGE_EXTENSIONS.contains(ext) && href.contains("cover", ignoreCase = true)
        }
    }

    private fun extractCoverFromZip(
        context: Context,
        bookId: String,
        zipFile: ZipFile,
        opfFolder: String,
        coverHref: String
    ): String? {
        val coverFile = File(context.filesDir, "covers/$bookId.jpg")
        if (coverFile.exists() && coverFile.length() > 0) {
            return coverFile.absolutePath
        }
        val entry = findZipEntry(zipFile, opfFolder, coverHref) ?: return null
        coverFile.parentFile?.mkdirs()
        val tempFile = File(coverFile.parentFile, "$bookId.jpg.tmp")
        zipFile.getInputStream(entry).use { input ->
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

    fun parse(filePath: String, context: Context? = null, bookId: String? = null): EpubBookInfo {
        var title = "Unknown Title"
        var author = "Unknown Author"
        var publisher: String? = null
        var description: String? = null
        var seriesTitle: String? = null
        var seriesNumber: Float? = null
        var novelSite: String? = null
        var novelId: String? = null
        var opfFolder = ""
        var coverPath: String? = null
        val chapters = mutableListOf<EpubChapter>()

        try {
            ZipFile(filePath).use { zipFile ->
                val containerEntry = zipFile.getEntry("META-INF/container.xml")
                    ?: throw IllegalArgumentException("Not a valid EPUB: missing container.xml")

                val opfPath = zipFile.getInputStream(containerEntry).use { containerInput ->
                    parseContainerForOpfPath(containerInput)
                }

                val opfFile = File(opfPath)
                opfFolder = opfFile.parent?.replace("\\", "/")?.let {
                    if (it.isNotEmpty()) "$it/" else ""
                } ?: ""

                val opfEntry = zipFile.getEntry(opfPath)
                if (opfEntry != null) {
                    val factory = createSecureDocumentBuilderFactory(namespaceAware = true)
                    val doc = zipFile.getInputStream(opfEntry).use { opfInput ->
                        factory.newDocumentBuilder().parse(opfInput)
                    }

                    firstTagText(doc, "title")?.let { title = it }
                    firstTagText(doc, "creator")?.let { author = it }
                    firstTagText(doc, "publisher")?.let { publisher = it }
                    firstTagText(doc, "description")?.let { description = it }

                    var metaCoverId: String? = null
                    val metaNodes = doc.getElementsByTagName("meta")
                    for (i in 0 until metaNodes.length) {
                        val meta = metaNodes.item(i) as? Element ?: continue
                        val name = meta.getAttribute("name")
                        val property = meta.getAttribute("property")
                        val content = meta.getAttribute("content")

                        if (name.equals("cover", ignoreCase = true) && content.isNotBlank()) {
                            metaCoverId = content
                        }
                        if (name.equals("calibre:series", ignoreCase = true) ||
                            property.equals("belongs-to-collection", ignoreCase = true)
                        ) {
                            val value = if (content.isNotEmpty()) content else meta.textContent.trim()
                            if (value.isNotEmpty()) seriesTitle = value
                        }
                        if (name.equals("calibre:series_index", ignoreCase = true) ||
                            property.equals("group-position", ignoreCase = true)
                        ) {
                            val numStr = if (content.isNotEmpty()) content else meta.textContent.trim()
                            seriesNumber = numStr.toFloatOrNull()
                        }
                        // narou-downloader（Epub3Builder.kt の content.opf）が書く作品 ID。更新しても変わらない
                        if (property == "novel:site") novelSite = meta.textContent.trim().ifEmpty { null }
                        if (property == "novel:id") novelId = meta.textContent.trim().ifEmpty { null }
                    }

                    val manifestMap = mutableMapOf<String, String>()
                    val itemNodesList = mutableListOf<Element>()
                    val itemNodes = doc.getElementsByTagName("item")
                    for (i in 0 until itemNodes.length) {
                        val item = itemNodes.item(i) as? Element ?: continue
                        val itemId = item.getAttribute("id")
                        val itemHref = item.getAttribute("href")
                        manifestMap[itemId] = itemHref
                        itemNodesList.add(item)
                    }

                    // EPUB3 properties="cover-image" / EPUB2 <meta name="cover"> を優先して表紙特定
                    val coverHref = itemNodesList.firstOrNull { item ->
                        item.getAttribute("properties").split(" ").any { it == "cover-image" }
                    }?.getAttribute("href")
                        ?: metaCoverId?.let { manifestMap[it] }
                        ?: findCoverHrefByName(manifestMap)

                    var tocHref: String? = null
                    var isNcx = false

                    val navItem = itemNodesList.firstOrNull {
                        it.getAttribute("properties").split(" ").contains("nav")
                    }
                    if (navItem != null) {
                        tocHref = navItem.getAttribute("href")
                    }

                    if (tocHref == null) {
                        val ncxItem = itemNodesList.firstOrNull {
                            it.getAttribute("media-type") == "application/x-dtbncx+xml"
                        }
                        if (ncxItem != null) {
                            tocHref = ncxItem.getAttribute("href")
                            isNcx = true
                        }
                    }

                    if (tocHref == null) {
                        val fallbackItem = itemNodesList.firstOrNull {
                            val href = it.getAttribute("href").lowercase()
                            href.contains("toc") && (href.endsWith(".xhtml") || href.endsWith(".html"))
                        }
                        if (fallbackItem != null) {
                            tocHref = fallbackItem.getAttribute("href")
                        }
                    }

                    val tocMap = mutableMapOf<String, String>()
                    if (tocHref != null) {
                        try {
                            val tocEntry = findZipEntry(zipFile, opfFolder, tocHref)
                            if (tocEntry != null) {
                                val tocFactory = createSecureDocumentBuilderFactory(namespaceAware = false)
                                val tocDoc = zipFile.getInputStream(tocEntry).use { ins ->
                                    tocFactory.newDocumentBuilder().parse(ins)
                                }

                                val cleanTocHref = decodeHref(tocHref)
                                val tocFolder = File(cleanTocHref).parent?.replace("\\", "/")
                                    ?.let { if (it.isNotEmpty()) "$it/" else "" } ?: ""

                                if (isNcx || tocHref.endsWith(".ncx", ignoreCase = true)) {
                                    val navPoints = tocDoc.getElementsByTagName("navPoint")
                                    for (j in 0 until navPoints.length) {
                                        val navPoint = navPoints.item(j) as? Element ?: continue
                                        val contentEl = navPoint.getElementsByTagName("content").item(0) as? Element
                                        val src = contentEl?.getAttribute("src") ?: ""
                                        val labelEl = navPoint.getElementsByTagName("navLabel").item(0) as? Element
                                        val textEl = labelEl?.getElementsByTagName("text")?.item(0) as? Element
                                        val titleText = textEl?.textContent?.trim() ?: ""
                                        if (src.isNotEmpty() && titleText.isNotEmpty()) {
                                            val resolvedPath = normalizeRelativePath(tocFolder, src)
                                            tocMap[resolvedPath] = titleText
                                        }
                                    }
                                } else {
                                    val aTags = tocDoc.getElementsByTagName("a")
                                    for (j in 0 until aTags.length) {
                                        val a = aTags.item(j) as? Element ?: continue
                                        val aHref = a.getAttribute("href")
                                        val aText = a.textContent?.trim() ?: ""
                                        if (aHref.isNotEmpty() && aText.isNotEmpty()) {
                                            val resolvedPath = normalizeRelativePath(tocFolder, aHref)
                                            if (!tocMap.containsKey(resolvedPath)) {
                                                tocMap[resolvedPath] = aText
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Error parsing TOC: ${e.message}", e)
                        }
                    }

                    val itemrefNodes = doc.getElementsByTagName("itemref")
                    for (i in 0 until itemrefNodes.length) {
                        val itemref = itemrefNodes.item(i) as? Element ?: continue
                        val idref = itemref.getAttribute("idref")
                        val href = manifestMap[idref]
                        if (href != null) {
                            val resolvedHref = normalizeRelativePath("", href)
                            val chapterTitle = tocMap[resolvedHref] ?: "Chapter ${i + 1}"
                            chapters.add(EpubChapter(chapterTitle, href))
                        }
                    }

                    if (context != null && bookId != null && coverHref != null) {
                        coverPath = extractCoverFromZip(context, bookId, zipFile, opfFolder, coverHref)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing epub: ${e.message}", e)
            title = File(filePath).nameWithoutExtension
        }

        val novelKey = if (novelSite != null && novelId != null) "${novelSite}_$novelId" else null
        return EpubBookInfo(title, author, opfFolder, chapters, coverPath, publisher, description, seriesTitle, seriesNumber, novelKey)
    }

    private fun firstTagText(doc: Document, localName: String): String? {
        val nsNodes = doc.getElementsByTagNameNS("*", localName)
        if (nsNodes.length > 0) {
            val text = nsNodes.item(0).textContent?.trim()
            if (!text.isNullOrEmpty()) return text
        }
        val dcNodes = doc.getElementsByTagName("dc:$localName")
        if (dcNodes.length > 0) {
            val text = dcNodes.item(0).textContent?.trim()
            if (!text.isNullOrEmpty()) return text
        }
        return null
    }

    private fun parseContainerForOpfPath(inputStream: InputStream): String {
        val factory = createSecureDocumentBuilderFactory(namespaceAware = false)
        val doc = factory.newDocumentBuilder().parse(inputStream)
        val rootfiles = doc.getElementsByTagName("rootfile")
        if (rootfiles.length > 0) {
            val rootfile = rootfiles.item(0) as Element
            return rootfile.getAttribute("full-path")
        }
        throw IllegalArgumentException("container.xml does not contain a rootfile")
    }

    fun getChapterContent(filePath: String, opfFolder: String, href: String, encoding: String? = null): String {
        try {
            ZipFile(filePath).use { zipFile ->
                val entry = findZipEntry(zipFile, opfFolder, href)
                if (entry != null) {
                    val charset = if (!encoding.isNullOrBlank()) {
                        runCatching { java.nio.charset.Charset.forName(encoding) }.getOrDefault(Charsets.UTF_8)
                    } else {
                        Charsets.UTF_8
                    }
                    return zipFile.getInputStream(entry).bufferedReader(charset).use { it.readText() }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error reading chapter $href: ${e.message}", e)
        }
        return "<html><body><p>章を読み込めませんでした</p></body></html>"
    }

    private fun decodeHref(rawHref: String): String {
        val withoutFragment = rawHref.substringBefore('#')
        return runCatching { java.net.URLDecoder.decode(withoutFragment, "UTF-8") }
            .getOrDefault(withoutFragment)
            .replace('\\', '/')
    }

    private fun findZipEntry(zipFile: ZipFile, opfFolder: String, href: String): ZipEntry? {
        val cleanHref = decodeHref(href)
        val directPath = if (cleanHref.startsWith("/")) cleanHref.substring(1) else "$opfFolder$cleanHref"
        val normalizedPath = normalizeRelativePath(if (cleanHref.startsWith("/")) "" else opfFolder, cleanHref)
        if (normalizedPath.startsWith("..")) return null

        zipFile.getEntry(directPath)?.let { return it }
        zipFile.getEntry(normalizedPath)?.let { return it }

        val targetSuffix = normalizedPath.trimStart('/')
        val entries = zipFile.entries()
        while (entries.hasMoreElements()) {
            val next = entries.nextElement()
            val name = next.name.replace('\\', '/')
            if (name.equals(targetSuffix, ignoreCase = true) || name.endsWith("/$targetSuffix", ignoreCase = true)) {
                return next
            }
        }
        return null
    }

    internal fun normalizeRelativePath(baseFolder: String, relativePath: String): String {
        return try {
            val decoded = decodeHref(relativePath)
            val combined = if (baseFolder.isNotEmpty() && !decoded.startsWith("/")) {
                "$baseFolder$decoded"
            } else {
                decoded
            }

            val parts = combined.split("/")
            val stack = mutableListOf<String>()
            for (part in parts) {
                if (part == "." || part.isEmpty()) continue
                if (part == "..") {
                    if (stack.isNotEmpty() && stack.last() != "..") {
                        stack.removeAt(stack.size - 1)
                    } else {
                        stack.add("..")
                    }
                } else {
                    stack.add(part)
                }
            }
            stack.joinToString("/")
        } catch (_: Exception) {
            relativePath.substringBefore('#')
        }
    }
}
