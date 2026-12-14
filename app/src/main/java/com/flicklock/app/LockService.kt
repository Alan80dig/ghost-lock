package com.flicklock.app

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class LockService : Service() {

    private lateinit var sensorController: SensorController

    companion object {
        const val CHANNEL_ID = "ghost_lock_service"
        const val NOTIFICATION_ID = 1

        @Volatile
        private var instance: LockService? = null

        @Volatile
        var stoppedByUser = false

        fun getInstance(): LockService? = instance

        fun startIfPermitted(context: Context) {
            if (stoppedByUser) return
            try {
                context.startForegroundService(Intent(context, LockService::class.java))
            } catch (_: Exception) {
                try {
                    context.startService(Intent(context, LockService::class.java))
                } catch (_: Exception) {}
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LockService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        
        createNotificationChannel()

        // Инициализируем контроллер, передаем ему лямбду для блокировки
        sensorController = SensorController(this) {
            val accessibilityService = GhostAccessibilityService.getInstance()
            if (accessibilityService == null) {
                FlickLog.e({ "Accessibility service not enabled — cannot lock" })
                false
            } else {
                accessibilityService.lockScreen()
            }
        }

        // Связываем SensorController с GhostAccessibilityService для Heartbeat
        GhostAccessibilityService.setSensorController(sensorController)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification("Защита активна"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification("Защита активна"))
        }

        when (intent?.action) {
            "STOP_SERVICE" -> {
                stoppedByUser = true
                sensorController.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

        // Запускаем контроллер, если он еще не запущен
        if (!sensorControllerIsRunning()) {
            sensorController.start()
        }

        return START_STICKY
    }

    // Проверка, запущен ли контроллер (костыль, так как start() идемпотентен, но лучше не вызывать его зря)
    private var isControllerStarted = false
    private fun sensorControllerIsRunning(): Boolean = isControllerStarted
    private fun markControllerStarted() { isControllerStarted = true }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        sensorController.updateOrientation(newConfig)
    }

    fun updateTwistSensitivity(level: Int) {
        sensorController.updateTwistSensitivity(level)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FlickLock",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Статус защиты FlickLock"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = Intent(this, LockService::class.java).apply {
            action = "STOP_SERVICE"
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("FlickLock")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_media_pause, "ОТКЛЮЧИТЬ", stopPendingIntent)
            .build()
    }

    override fun onDestroy() {
        instance = null
        sensorController.stop()
        //Отвязываем SensorController
        GhostAccessibilityService.setSensorController(null)
        super.onDestroy()
    }
}