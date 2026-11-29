package cc.namekuji.tumugi.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import cc.namekuji.tumugi.MainActivity
import cc.namekuji.tumugi.R
import cc.namekuji.tumugi.data.AppDatabase
import cc.namekuji.tumugi.data.AppSettings
import cc.namekuji.tumugi.data.Book
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

class TumugiWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        val dbScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dbScope.launch {
            try {
                val db = AppDatabase.getDatabase(context)
                val settings = db.appSettingsDao().getSettingsDirect()
                val allBooks = db.bookDao().getAllBooksDirect()

                for (appWidgetId in appWidgetIds) {
                    val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
                    val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
                    val isMultiBook = minHeight >= 100
                    updateAppWidget(context, appWidgetManager, appWidgetId, allBooks, settings, isMultiBook)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
                dbScope.cancel()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        val pendingResult = goAsync()
        val dbScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dbScope.launch {
            try {
                val db = AppDatabase.getDatabase(context)
                val settings = db.appSettingsDao().getSettingsDirect()
                val minHeight = newOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
                val isMultiBook = minHeight >= 100
                val books = if (isMultiBook) {
                    db.bookDao().getAllBooksDirect()
                } else {
                    val lastId = settings?.lastReadBookId
                    if (lastId != null) listOfNotNull(db.bookDao().getBookById(lastId)) else emptyList()
                }
                updateAppWidget(context, appWidgetManager, appWidgetId, books, settings, isMultiBook)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
                dbScope.cancel()
            }
        }
    }

    private fun decodeSampledCover(coverFile: File, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (!coverFile.exists() || coverFile.length() == 0L) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(coverFile.absolutePath, bounds)
            var inSampleSize = 1
            if (bounds.outHeight > reqHeight || bounds.outWidth > reqWidth) {
                val halfHeight = bounds.outHeight / 2
                val halfWidth = bounds.outWidth / 2
                while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                    inSampleSize *= 2
                }
            }
            val opts = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
            BitmapFactory.decodeFile(coverFile.absolutePath, opts)
        } catch (_: Exception) {
            null
        }
    }

    private fun updateAppWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        allBooks: List<Book>,
        settings: AppSettings?,
        isMultiBook: Boolean
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_layout)

        if (isMultiBook) {
            views.setViewVisibility(R.id.widget_single_container, View.GONE)
            views.setViewVisibility(R.id.widget_list_container, View.VISIBLE)

            val sortedList = when (settings?.widgetSortType ?: 0) {
                1 -> allBooks.sortedBy { it.title }
                2 -> allBooks.sortedByDescending { it.progressFraction }
                else -> allBooks.sortedByDescending { it.lastReadAt }
            }

            val finalBooks = if (settings?.widgetPinFavorites == true) {
                val (favs, others) = sortedList.partition { it.isFavorite }
                favs + others
            } else {
                sortedList
            }

            val rowIds = listOf(R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3)
            val titleIds = listOf(R.id.widget_row_1_title, R.id.widget_row_2_title, R.id.widget_row_3_title)
            val progressIds = listOf(R.id.widget_row_1_progress, R.id.widget_row_2_progress, R.id.widget_row_3_progress)
            val coverIds = listOf(R.id.widget_row_1_cover, R.id.widget_row_2_cover, R.id.widget_row_3_cover)
            val dividerIds = listOf(R.id.widget_divider_1, R.id.widget_divider_2)

            for (i in 0 until 3) {
                if (i < finalBooks.size) {
                    val book = finalBooks[i]
                    views.setViewVisibility(rowIds[i], View.VISIBLE)
                    if (i < 2) views.setViewVisibility(dividerIds[i], View.VISIBLE)

                    views.setTextViewText(titleIds[i], book.title)
                    views.setTextViewText(progressIds[i], "${book.progressPercent}%")

                    val coverFile = book.coverImagePath?.let { File(it) } ?: File(context.filesDir, "covers/${book.id}.jpg")
                    val bitmap = decodeSampledCover(coverFile, 96, 144)
                    if (bitmap != null) {
                        views.setImageViewBitmap(coverIds[i], bitmap)
                    } else {
                        views.setImageViewResource(coverIds[i], R.drawable.app_icon)
                    }

                    val intent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        data = Uri.parse("tumugi://book/${book.id}")
                        putExtra("bookId", book.id)
                    }
                    val pendingIntent = PendingIntent.getActivity(
                        context, book.id.hashCode(), intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(rowIds[i], pendingIntent)
                } else {
                    views.setViewVisibility(rowIds[i], View.GONE)
                    if (i < 2) views.setViewVisibility(dividerIds[i], View.GONE)
                }
            }
        } else {
            views.setViewVisibility(R.id.widget_single_container, View.VISIBLE)
            views.setViewVisibility(R.id.widget_list_container, View.GONE)

            val lastBookId = settings?.lastReadBookId
            val lastBook = if (lastBookId != null) allBooks.find { it.id == lastBookId } else null

            if (lastBook != null) {
                views.setTextViewText(R.id.widget_title, lastBook.title)
                views.setTextViewText(R.id.widget_progress, "${lastBook.progressPercent}%")

                val coverFile = lastBook.coverImagePath?.let { File(it) } ?: File(context.filesDir, "covers/${lastBook.id}.jpg")
                val bitmap = decodeSampledCover(coverFile, 144, 216)
                if (bitmap != null) {
                    views.setImageViewBitmap(R.id.widget_cover, bitmap)
                } else {
                    views.setImageViewResource(R.id.widget_cover, R.drawable.app_icon)
                }

                val intent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    data = Uri.parse("tumugi://book/${lastBook.id}")
                    putExtra("bookId", lastBook.id)
                }
                val pendingIntent = PendingIntent.getActivity(
                    context, lastBook.id.hashCode(), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_container, pendingIntent)
            } else {
                views.setTextViewText(R.id.widget_title, "履歴なし")
                views.setTextViewText(R.id.widget_progress, "本棚を開く")
                views.setImageViewResource(R.id.widget_cover, R.drawable.app_icon)

                val intent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pendingIntent = PendingIntent.getActivity(
                    context, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_container, pendingIntent)
            }
        }

        appWidgetManager.updateAppWidget(appWidgetId, views)
    }

    companion object {
        fun triggerUpdate(context: Context) {
            val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(
                ComponentName(context, TumugiWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            val intent = Intent(context, TumugiWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(intent)
        }
    }
}
