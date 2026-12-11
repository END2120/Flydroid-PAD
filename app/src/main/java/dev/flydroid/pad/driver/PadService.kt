package dev.flydroid.pad.driver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dev.flydroid.pad.MainActivity
import dev.flydroid.pad.R

/**
 * 仮想ゲームパッドを使っている間、アプリが止められないようにする常駐サービス。
 * USB の読み取りと仮想デバイスへの送信は Pad / DriverEngine が行う。
 */
class PadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            DriverEngine.stop(this)
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = buildNotification(this)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(ID, notification)
            }
        } catch (t: Throwable) {
            dev.flydroid.pad.AppLog.e("常駐を開始できませんでした", t)
        }
        return START_NOT_STICKY
    }

    companion object {
        const val CHANNEL = "driver"
        const val ID = 1
        const val ACTION_STOP = "dev.flydroid.pad.STOP_DRIVER"

        fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(CHANNEL, "ゲームパッドとして使用中", NotificationManager.IMPORTANCE_LOW)
            ch.description = "Vader 5 Pro を仮想ゲームパッドとして動かしている間に表示します"
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }

        private fun buildNotification(context: Context): Notification {
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getService(
                context, 1,
                Intent(context, PadService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Vader 5 Pro をゲームパッドとして使用中")
                .setContentText("タップで設定を開きます")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null, "停止", stop).build())
                .build()
        }
    }
}
