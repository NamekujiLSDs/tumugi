package cc.namekuji.tumugi.sync

import android.content.Context
import android.util.Log
import cc.namekuji.tumugi.data.Book
import cc.namekuji.tumugi.data.BookDao
import cc.namekuji.tumugi.data.BookFormat
import cc.namekuji.tumugi.data.ReadStatus
import cc.namekuji.tumugi.model.EpubChapter
import cc.namekuji.tumugi.model.EpubParser
import cc.namekuji.tumugi.model.createSecureDocumentBuilderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** WebDAV 上の 1 冊分の進捗（<syncKey>.json の中身）。 */
data class RemoteProgress(
    val updatedAt: Long,
    val chapterIndex: Int,
    val chapterHref: String?,
    val chapterTitle: String?,
    val scroll: Float,
    val status: String
)

/**
 * 読書進捗を WebDAV（Nextcloud など）で端末間に共有する。
 *
 * - 本ごとに `<WebDAV URL>/tumugi/<syncKey>.json` を置く。端末ごとに持っている本が違っても、
 *   自分が持っている本のファイルだけを読み書きする。本を消してもサーバーのファイルは消さない。
 * - 新しい方（RemoteProgress.updatedAt と Book.lastReadAt の大きい方）を残す。
 * - 送れなかった本は prefs の pending に残し、通信が戻ったとき（TumugiApplication の NetworkCallback）
 *   や起動時（MainActivity.onStart）の syncAll で送る。
 * - syncAll は PROPFIND で一覧と ETag を 1 回で取り、前回と ETag が違うファイルだけ GET する。
 *
 * WebDAV の仕様: RFC 4918 https://www.rfc-editor.org/rfc/rfc4918 （PROPFIND 9.1, MKCOL 9.3）
 */
class ProgressSync(context: Context, private val bookDao: BookDao) {

    data class Config(val url: String, val user: String, val password: String)

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 本を開くときに使う。待たせないよう短く切る。 */
    private val quickClient = client.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .build()

    /** 同期処理を 1 つずつ動かす（未送信リストと ETag の読み書きがぶつからないように）。 */
    private val mutex = Mutex()

    var config: Config?
        get() {
            val url = prefs.getString(KEY_URL, "").orEmpty()
            if (url.isBlank()) return null
            return Config(url, prefs.getString(KEY_USER, "").orEmpty(), prefs.getString(KEY_PASSWORD, "").orEmpty())
        }
        set(value) {
            prefs.edit()
                .putString(KEY_URL, value?.url?.trim().orEmpty())
                .putString(KEY_USER, value?.user?.trim().orEmpty())
                .putString(KEY_PASSWORD, value?.password.orEmpty())
                .apply()
        }

    /** 接続を確かめ、保存用フォルダを作る。失敗したらその理由を返す。 */
    suspend fun testConnection(config: Config): String? = withContext(Dispatchers.IO) {
        runCatching { propfind(config, client); null }
            .getOrElse { it.message ?: it.javaClass.simpleName }
    }

    /** 読書位置が変わった本を未送信として記録する。 */
    fun markDirty(bookId: String) = synchronized(this) {
        prefs.edit().putStringSet(KEY_PENDING, pendingIds() + bookId).apply()
    }

    private fun pendingIds(): Set<String> = synchronized(this) {
        prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty().toSet()
    }

    private fun clearPending(bookId: String) = synchronized(this) {
        prefs.edit().putStringSet(KEY_PENDING, pendingIds() - bookId).apply()
    }

    /**
     * 本を開くときに呼ぶ。サーバーの方が新しければ DB に反映した Book を返す。
     * 通信できないとき・設定が無いときは渡された Book をそのまま返す。
     */
    suspend fun syncOnOpen(book: Book): Book = withContext(Dispatchers.IO) {
        val config = config ?: return@withContext book
        withTimeoutOrNull(OPEN_TIMEOUT_MS) {
            mutex.withLock {
                runCatching { syncOne(config, book, quickClient) }
                    .onFailure { Log.w(TAG, "syncOnOpen: ${it.message}") }
                    .getOrNull()
            }
        } ?: book
    }

    /** 未送信の本だけ送る。リーダーを閉じたとき・バックグラウンドに回ったときに呼ぶ。 */
    suspend fun syncPending() = withContext(Dispatchers.IO) {
        val config = config ?: return@withContext
        mutex.withLock {
            runCatching { syncPendingLocked(config) }
                .onFailure { Log.w(TAG, "syncPending: ${it.message}") }
        }
    }

    /** 未送信分を送り、ほかの端末で更新された本を取り込む。起動時と通信復帰時に呼ぶ。 */
    suspend fun syncAll() = withContext(Dispatchers.IO) {
        val config = config ?: return@withContext
        mutex.withLock {
            runCatching {
                syncPendingLocked(config)
                val books = bookDao.getAllBooksDirect().mapNotNull { ensureKey(it).takeIf { b -> b.syncKey != null } }
                val booksByKey = books.groupBy { it.syncKey!! }
                for ((key, etag) in propfind(config, client)) {
                    val localBooks = booksByKey[key] ?: continue
                    if (etag != null && prefs.getString(etagPrefKey(key), null) == etag) continue
                    for (book in localBooks) {
                        syncOne(config, bookDao.getBookById(book.id) ?: continue, client)
                    }
                }
            }.onFailure { Log.w(TAG, "syncAll: ${it.message}") }
        }
    }

    private suspend fun syncPendingLocked(config: Config) {
        for (id in pendingIds()) {
            val book = bookDao.getBookById(id)
            if (book == null) {
                clearPending(id)
                continue
            }
            syncOne(config, book, client)
        }
    }

    /**
     * 1 冊分を同期する。サーバーの方が新しければ取り込み、手元の方が新しくて未送信なら送る。
     * mutex を持った状態で呼ぶこと。
     */
    private suspend fun syncOne(config: Config, original: Book, http: OkHttpClient): Book {
        val book = ensureKey(original)
        val key = book.syncKey ?: return book
        val (remote, etag) = get(config, key, http)

        if (remote != null && remote.updatedAt > book.lastReadAt) {
            val applied = applyRemote(book, remote)
            saveEtag(key, etag)
            clearPending(book.id)
            return applied
        }
        if (book.id in pendingIds()) {
            if (remote == null || book.lastReadAt > remote.updatedAt) {
                saveEtag(key, put(config, key, toJson(book), http))
            }
            clearPending(book.id)
        }
        return book
    }

    /** Book に同期キーが無ければ作って保存する。EPUB の中身が無いときは作らない。 */
    private suspend fun ensureKey(book: Book): Book {
        if (book.syncKey != null) return book
        val novelKey = when (book.formatType) {
            BookFormat.EPUB -> {
                if (!File(book.filePath).exists()) return book
                EpubParser.parse(book.filePath).novelKey
            }
            BookFormat.CBZ -> null
        }
        val key = buildKey(novelKey, book.title, book.author)
        bookDao.setSyncKey(book.id, key)
        return book.copy(syncKey = key)
    }

    /** サーバーの進捗を手元の本に当てはめて DB に保存する。 */
    private suspend fun applyRemote(book: Book, remote: RemoteProgress): Book {
        val chapters = when (book.formatType) {
            BookFormat.EPUB -> EpubParser.parse(book.filePath).chapters
            // CBZ はページ番号だけで合わせる
            BookFormat.CBZ -> List(book.totalChapters) { EpubChapter("", "") }
        }
        val resolved = resolveChapter(chapters, remote)
        val (index, scroll) = resolved ?: (chapters.lastIndex.coerceAtLeast(0) to 0f)
        val status = when {
            resolved == null -> ReadStatus.READING // 手元に無い話まで読まれている
            else -> runCatching { ReadStatus.valueOf(remote.status) }.getOrDefault(ReadStatus.READING)
        }
        val progressJson = runCatching { JSONObject(book.chapterProgressJson) }.getOrElse { JSONObject() }
            .put(index.toString(), scroll.toDouble())
        val updated = book.copy(
            currentChapterIndex = index,
            scrollPosition = scroll,
            readStatus = status,
            lastReadAt = remote.updatedAt,
            finishedAt = if (status == ReadStatus.COMPLETED) book.finishedAt ?: remote.updatedAt else book.finishedAt,
            chapterProgressJson = progressJson.toString()
        )
        bookDao.update(updated)
        return updated
    }

    private fun toJson(book: Book): String {
        val chapter = if (book.formatType == BookFormat.EPUB) {
            EpubParser.parse(book.filePath).chapters.getOrNull(book.currentChapterIndex)
        } else {
            null
        }
        return JSONObject()
            .put("updatedAt", book.lastReadAt)
            .put("chapterIndex", book.currentChapterIndex)
            .put("chapterHref", chapter?.href ?: JSONObject.NULL)
            .put("chapterTitle", chapter?.title ?: JSONObject.NULL)
            .put("scroll", book.scrollPosition.toDouble())
            .put("status", book.readStatus.name)
            .put("title", book.title) // サーバー上で人が見て分かるように入れるだけ
            .toString()
    }

    private fun fromJson(text: String): RemoteProgress {
        val json = JSONObject(text)
        return RemoteProgress(
            updatedAt = json.getLong("updatedAt"),
            chapterIndex = json.optInt("chapterIndex", 0),
            chapterHref = json.optString("chapterHref").takeIf { it.isNotEmpty() && !json.isNull("chapterHref") },
            chapterTitle = json.optString("chapterTitle").takeIf { it.isNotEmpty() && !json.isNull("chapterTitle") },
            scroll = json.optDouble("scroll", 0.0).toFloat().coerceIn(0f, 1f),
            status = json.optString("status", ReadStatus.READING.name)
        )
    }

    private fun saveEtag(key: String, etag: String?) {
        prefs.edit().apply {
            if (etag != null) putString(etagPrefKey(key), etag) else remove(etagPrefKey(key))
        }.apply()
    }

    // ---- WebDAV ----

    private fun dirUrl(config: Config): HttpUrl =
        config.url.trim().trimEnd('/').toHttpUrl().newBuilder().addPathSegment(REMOTE_DIR).addPathSegment("").build()

    private fun fileUrl(config: Config, key: String): HttpUrl =
        config.url.trim().trimEnd('/').toHttpUrl().newBuilder().addPathSegment(REMOTE_DIR).addPathSegment("$key.json").build()

    private fun request(config: Config, url: HttpUrl) = Request.Builder()
        .url(url)
        .header("Authorization", Credentials.basic(config.user, config.password))

    /** サーバーの進捗を取る。ファイルが無ければ (null, null)。 */
    private fun get(config: Config, key: String, http: OkHttpClient): Pair<RemoteProgress?, String?> {
        http.newCall(request(config, fileUrl(config, key)).get().build()).execute().use { res ->
            if (res.code == 404) return null to null
            if (!res.isSuccessful) throw IOException("GET ${res.code}")
            return fromJson(res.body!!.string()) to res.header("ETag")
        }
    }

    /** 進捗を書き込み、返ってきた ETag を返す。フォルダが無ければ作ってからもう一度送る。 */
    private fun put(config: Config, key: String, json: String, http: OkHttpClient): String? {
        val body = json.toRequestBody(JSON_TYPE)
        repeat(2) { attempt ->
            http.newCall(request(config, fileUrl(config, key)).put(body).build()).execute().use { res ->
                if (res.isSuccessful) return res.header("ETag")
                // Nextcloud は親フォルダが無いと 404 か 409 を返す
                if (attempt == 0 && (res.code == 404 || res.code == 409)) mkcol(config, http)
                else throw IOException("PUT ${res.code}")
            }
        }
        return null
    }

    private fun mkcol(config: Config, http: OkHttpClient) {
        http.newCall(request(config, dirUrl(config)).method("MKCOL", null).build()).execute().use { res ->
            // 405 はすでにある
            if (!res.isSuccessful && res.code != 405) throw IOException("MKCOL ${res.code}")
        }
    }

    /** 保存用フォルダの中身を「キー → ETag」で返す。フォルダが無ければ作って空を返す。 */
    private fun propfind(config: Config, http: OkHttpClient): Map<String, String?> {
        val body = PROPFIND_BODY.toRequestBody(XML_TYPE)
        val req = request(config, dirUrl(config)).method("PROPFIND", body).header("Depth", "1").build()
        http.newCall(req).execute().use { res ->
            if (res.code == 404) {
                mkcol(config, http)
                return emptyMap()
            }
            if (res.code != 207) throw IOException("PROPFIND ${res.code}")
            return parsePropfind(res.body!!.byteStream())
        }
    }

    companion object {
        private const val TAG = "ProgressSync"
        const val PREFS_NAME = "progress_sync" // res/xml/backup_rules.xml でバックアップから外している
        private const val KEY_URL = "url"
        private const val KEY_USER = "user"
        private const val KEY_PASSWORD = "password"
        private const val KEY_PENDING = "pending"
        private const val REMOTE_DIR = "tumugi"
        private const val OPEN_TIMEOUT_MS = 4_000L
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val XML_TYPE = "application/xml; charset=utf-8".toMediaType()
        private const val PROPFIND_BODY =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/></d:prop></d:propfind>"""

        private fun etagPrefKey(key: String) = "etag_$key"

        /**
         * 同期キーを作る。作品 ID（narou-downloader の "NAROU_n1234ab" など）があればそれを、
         * 無ければタイトルと著者のハッシュを使う。WebDAV のファイル名に使える文字だけにする。
         */
        internal fun buildKey(novelKey: String?, title: String, author: String): String {
            if (!novelKey.isNullOrBlank()) return novelKey.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val digest = MessageDigest.getInstance("SHA-1").digest("${title.trim()}\n${author.trim()}".toByteArray())
            return "t_" + digest.joinToString("") { "%02x".format(it) }
        }

        /**
         * サーバーの読書位置が手元の何話目にあたるかを返す。手元に無い話を指していたら null。
         * 1. ファイル名が同じで話のタイトルも同じ話
         * 2. タイトルが同じ話（複数あれば元の番号に近い方）。話の削除・差し込みで番号がずれた場合
         * 3. ファイル名が同じ話（作者が話のタイトルを直した場合）
         * 4. 番号そのまま（CBZ や、ファイル名・タイトルが無い場合）
         */
        internal fun resolveChapter(chapters: List<EpubChapter>, remote: RemoteProgress): Pair<Int, Float>? {
            val byHref = remote.chapterHref?.let { href -> chapters.indexOfFirst { it.href == href } } ?: -1
            if (byHref >= 0 && (remote.chapterTitle == null || chapters[byHref].title == remote.chapterTitle)) {
                return byHref to remote.scroll
            }
            val byTitle = remote.chapterTitle?.let { title ->
                chapters.indices.filter { chapters[it].title == title }.minByOrNull { abs(it - remote.chapterIndex) }
            }
            if (byTitle != null) return byTitle to remote.scroll
            if (byHref >= 0) return byHref to remote.scroll
            if (remote.chapterIndex in chapters.indices) return remote.chapterIndex to remote.scroll
            return null
        }

        /** PROPFIND（207 Multi-Status）の応答から、.json ファイルの「キー → ETag」を取り出す。 */
        internal fun parsePropfind(xml: InputStream): Map<String, String?> {
            val doc = createSecureDocumentBuilderFactory(namespaceAware = true).newDocumentBuilder().parse(xml)
            val responses = doc.getElementsByTagNameNS("DAV:", "response")
            val result = mutableMapOf<String, String?>()
            for (i in 0 until responses.length) {
                val response = responses.item(i) as? Element ?: continue
                val href = response.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: continue
                val name = URLDecoder.decode(href.trimEnd('/').substringAfterLast('/'), "UTF-8")
                if (!name.endsWith(".json")) continue
                val etag = response.getElementsByTagNameNS("DAV:", "getetag").item(0)?.textContent?.trim()
                result[name.removeSuffix(".json")] = etag
            }
            return result
        }
    }
}
