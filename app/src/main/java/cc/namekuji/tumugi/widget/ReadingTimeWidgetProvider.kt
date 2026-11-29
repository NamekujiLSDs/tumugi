package cc.namekuji.tumugi.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import cc.namekuji.tumugi.MainActivity
import cc.namekuji.tumugi.R
import cc.namekuji.tumugi.data.AppDatabase
import cc.namekuji.tumugi.data.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.LocalDate

class ReadingTimeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        val dbScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dbScope.launch {
            try {
                val db = AppDatabase.getDatabase(context)
                val settings = db.appSettingsDao().getSettingsDirect()

                for (appWidgetId in appWidgetIds) {
                    updateAppWidget(context, appWidgetManager, appWidgetId, settings)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
                dbScope.cancel()
            }
        }
    }

    private fun updateAppWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        settings: AppSettings?
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_reading_time_layout)

        val todayStr = LocalDate.now().toString()
        val todayTime = if (settings?.statsLastActiveDay == todayStr) settings.statsReadingTimeToday else 0L
        val totalTime = settings?.statsReadingTimeCumulative ?: 0L

        views.setTextViewText(R.id.widget_stats_today, formatDuration(todayTime))
        views.setTextViewText(R.id.widget_stats_total, formatDuration(totalTime))

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_reading_time_container, pendingIntent)

        appWidgetManager.updateAppWidget(appWidgetId, views)
    }

    private fun formatDuration(seconds: Long): String {
        val hrs = seconds / 3600L
        val mins = (seconds % 3600L) / 60L
        return if (hrs > 0) "${hrs}h${mins}m" else "${mins}m"
    }

    companion object {
        fun triggerUpdate(context: Context) {
            val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(
                ComponentName(context, ReadingTimeWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            val intent = Intent(context, ReadingTimeWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(intent)
        }
    }
}
