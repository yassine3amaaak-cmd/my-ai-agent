package com.myaiagent.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.myaiagent.app.InstallActivity
import com.myaiagent.app.R
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class ApkDownloadService : Service() {
    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, notification("جاهز لتنزيل البناء المعتمد"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
        Thread { download(url) }.start()
        return START_NOT_STICKY
    }

    private fun download(urlString: String) {
        try {
            val dir = File(filesDir, "apks").apply { mkdirs() }
            val target = File(dir, "agent-approved.apk")
            val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 60_000; requestMethod = "GET"
            }
            connection.connect()
            if (connection.responseCode !in 200..299) error("Download failed: ${connection.responseCode}")
            connection.inputStream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            val installIntent = Intent(this, InstallActivity::class.java).apply {
                putExtra(InstallActivity.EXTRA_APK_PATH, target.absolutePath)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pending = PendingIntent.getActivity(this, 10, installIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, notification("APK جاهز — اضغط لفتح مثبت النظام", pending))
        } catch (e: Exception) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, notification("تعذر تنزيل APK: ${e.message}"))
        } finally { stopSelf() }
    }

    private fun notification(text: String, pending: PendingIntent? = null): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("My AI Agent").setContentText(text)
        .setAutoCancel(true).apply { if (pending != null) setContentIntent(pending) }.build()

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Agent downloads", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object { const val EXTRA_URL = "apk_url"; private const val CHANNEL_ID = "agent_downloads"; private const val NOTIFICATION_ID = 77 }
}
