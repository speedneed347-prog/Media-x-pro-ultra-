package com.example.core.service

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
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ForegroundServiceStatus(
    val isRunning: Boolean = false,
    val title: String = "",
    val text: String = "Idle",
    val progress: Int = -1,
    val foregroundType: String = "dataSync",
    val lastUpdatedMs: Long = 0L,
)

class MediaDownloadForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                _serviceStatus.value = ForegroundServiceStatus(
                    isRunning = false,
                    title = "",
                    text = "Stopped",
                    progress = -1,
                    foregroundType = "dataSync",
                    lastUpdatedMs = System.currentTimeMillis(),
                )
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CANCEL_BROADCAST -> {
                sendBroadcast(Intent(BROADCAST_CANCEL_DOWNLOAD).setPackage(packageName))
                return START_NOT_STICKY
            }
            ACTION_START, ACTION_UPDATE -> {
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "MediaX Download" }
                val text = intent.getStringExtra(EXTRA_TEXT).orEmpty().ifBlank { "Preparing download…" }
                val progress = intent.getIntExtra(EXTRA_PROGRESS, -1)
                val notification = buildNotification(title, text, progress)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                _serviceStatus.value = ForegroundServiceStatus(
                    isRunning = true,
                    title = title,
                    text = text,
                    progress = progress,
                    foregroundType = "dataSync",
                    lastUpdatedMs = System.currentTimeMillis(),
                )
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        sendBroadcast(Intent(BROADCAST_CANCEL_DOWNLOAD).setPackage(packageName))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        _serviceStatus.value = ForegroundServiceStatus(
            isRunning = false,
            title = "",
            text = "Stopped (time limit reached)",
            progress = -1,
            foregroundType = "dataSync",
            lastUpdatedMs = System.currentTimeMillis(),
        )
        postTimeoutNotification()
        stopSelf(startId)
    }

    override fun onDestroy() {
        _serviceStatus.value = _serviceStatus.value.copy(
            isRunning = false,
            text = "Stopped",
            lastUpdatedMs = System.currentTimeMillis(),
        )
        super.onDestroy()
    }

    private fun postTimeoutNotification() {
        runCatching {
            ensureChannel()
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPi = PendingIntent.getActivity(
                this,
                2,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Download paused")
                .setContentText("Background time limit reached. Open MediaX to retry or resume.")
                .setAutoCancel(true)
                .setOngoing(false)
                .setContentIntent(openPi)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(TIMEOUT_NOTIFICATION_ID, notif)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Media Downloads",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Shows progress for active MediaX embedded engine downloads."
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(title: String, text: String, progress: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = Intent(this, MediaDownloadForegroundService::class.java).apply {
            action = ACTION_CANCEL_BROADCAST
        }
        val cancelPi = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(0, "Cancel", cancelPi)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (progress in 0..100) {
            builder.setProgress(100, progress, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "mediax_downloads"
        private const val NOTIFICATION_ID = 4201
        private const val TIMEOUT_NOTIFICATION_ID = 4202
        const val ACTION_START = "com.example.action.DOWNLOAD_START"
        const val ACTION_UPDATE = "com.example.action.DOWNLOAD_UPDATE"
        const val ACTION_STOP = "com.example.action.DOWNLOAD_STOP"
        const val ACTION_CANCEL_BROADCAST = "com.example.action.DOWNLOAD_CANCEL_BTN"
        const val BROADCAST_CANCEL_DOWNLOAD = "com.example.broadcast.CANCEL_DOWNLOAD"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_PROGRESS = "extra_progress"

        private val _serviceStatus = MutableStateFlow(ForegroundServiceStatus())
        val serviceStatus: StateFlow<ForegroundServiceStatus> = _serviceStatus.asStateFlow()

        fun startOrUpdate(context: Context, title: String, text: String, progress: Int) {
            val intent = Intent(context, MediaDownloadForegroundService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_PROGRESS, progress)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, MediaDownloadForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
