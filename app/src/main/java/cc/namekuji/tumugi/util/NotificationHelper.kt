package cc.namekuji.tumugi.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import cc.namekuji.tumugi.MainActivity
import cc.namekuji.tumugi.R

/**
 * アプリのシステム通知送出を管理するユーティリティ。
 *
 * 【設計意図】
 * - ステータスバーや通知シェードでアイコンが単なる白い四角形に潰れてしまう現象を防止するため、
 *   背景と外枠を完全に透過処理したアルファマスク専用アイコン（ic_stat_tumugi）をsmallIconに指定します。
 */
object NotificationHelper {
    private const val CHANNEL_ID = "tumugi_default_channel"
    private const val CHANNEL_NAME = "Tumugi 通知"

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Tumugi からのお知らせ・読書通知"
                enableVibration(true)
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    fun sendTestNotification(context: Context) {
        createNotificationChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tumugi)
            .setContentTitle("紡 - tumugi")
            .setContentText("通知アイコンのテスト送信です。「紡」の文字がモノクロアイコンとして綺麗に表示されます。")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(1001, notification)
    }
}
