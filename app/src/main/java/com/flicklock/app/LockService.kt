package com.flicklock.app

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlin.math.atan2
import kotlin.math.sqrt

class LockService : Service(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private lateinit var detector: GestureDetector
    private lateinit var screenReceiver: BroadcastReceiver

    private var isListening = false
    private var isProximityNear = false
    private var justLocked = false
    private var screenOnTime = 0L
    private var lastGestureTime = 0L

    companion object {
        const val CHANNEL_ID = "ghost_lock_service"
        const val NOTIFICATION_ID = 1
        private const val DEBOUNCE_MS = 1500L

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
       sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
       detector = GestureDetector(this)

       registerScreenReceiver()
       createNotificationChannel()

       val prefs = getSharedPreferences("ghost_prefs", Context.MODE_PRIVATE)

       // Миграция: старый sensitivity_flip → sensitivity_twist (один раз)
       if (!prefs.getBoolean("migrated_twist_v1", false)) {
           val old = prefs.getInt("sensitivity_flip", 85)
           prefs.edit()
            .putInt("sensitivity_twist", old)
            .putBoolean("migrated_twist_v1", true)
            .apply()
     }

      // Миграция v2: сброс на 50 (новый дефолт, lerp(72,32))
      if (!prefs.getBoolean("migrated_twist_v2", false)) {
           prefs.edit()
          .putInt("sensitivity_twist", 50)
          .putBoolean("migrated_twist_v2", true)
          .apply()
      }

      val twistSensitivity = prefs.getInt("sensitivity_twist", 50)
      detector.updateTwistSensitivity(twistSensitivity)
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
                stopListening()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

        val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        if (pm.isInteractive) {
            screenOnTime = System.currentTimeMillis()
            startListening()
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerScreenReceiver() {
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        if (BuildConfig.DEBUG) Log.d("FlickLock", "SCREEN_OFF — stop listening, reset camera flag")
                        GhostAccessibilityService.resetCameraFlag()
                        justLocked = false
                        stopListening()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        if (BuildConfig.DEBUG) Log.d("FlickLock", "SCREEN_ON — start sensors")
                        screenOnTime = System.currentTimeMillis()
                        if (!justLocked) startListening()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenReceiver, filter)
        }
    }

    private fun startListening() {
        if (isListening) return

        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val proximity = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)

        proximity?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }

        if (accel == null) return

        accel?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }

        detector.startCallMonitoring()
        detector.resetCooldown()   // ← новый метод: lastGestureTime = now        
        detector.onScreenOn() // калибрует offset при SCREEN_ON
        isListening = true
        justLocked = false
    }

    private fun stopListening() {
        sensorManager.unregisterListener(this)
        detector.stopCallMonitoring()
        isListening = false                
        detector.clear()
    }
    
    fun updateTwistSensitivity(level: Int) {
        detector.updateTwistSensitivity(level)
    }

    fun resetLockState() {
        justLocked = false
    }

    private var pitch = 0f
    private var roll = 0f
    private var ax = 0f
    private var ay = 0f
    private var az = 0f

    override fun onSensorChanged(event: SensorEvent) {
       if (!isListening) return

        when (event.sensor.type) {
           Sensor.TYPE_ACCELEROMETER -> {
               ax = event.values[0]
               ay = event.values[1]
               az = event.values[2]
               pitch = Math.toDegrees(atan2(ay.toDouble(), az.toDouble())).toFloat()
               roll = Math.toDegrees(
                   atan2(-ax.toDouble(), sqrt((ay * ay + az * az).toDouble()))
               ).toFloat()
           }
           Sensor.TYPE_PROXIMITY -> {
               isProximityNear = event.values[0] < 5f
               return
           }
           else -> return
        }

        if (isProximityNear) return
        if (System.currentTimeMillis() - screenOnTime < 500) return
        if (justLocked) return

        // TWIST работает только в портретной ориентации (кино/игры в альбомной — не блокируем)
        // Жест работает в обеих ориентациях. В альбомной offset больше (телефон
        // горизонтальнее), поэтому жест требует полного поворота экрана вниз
        // (effectiveAngle = angleDeg - offset >= 98°), т.е. экран должен быть
        // параллелен полу. Смотреть видео/играть в таком положении невозможно,
        // поэтому жест не мешает кино/играм — детекция видео/игр не нужна.
        // isPortrait оставлен для совместимости сигнатуры (не используется в детекторе).
        val isPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

        val now = System.currentTimeMillis()
        if (now - lastGestureTime < DEBOUNCE_MS) return

        val gesture = detector.onSensorChanged(pitch, roll, ax, ay, az, isPortrait, event.timestamp)
        if (gesture != null) {
            lastGestureTime = now
            triggerLock()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun triggerLock() {
        if (justLocked) return

        val accessibilityService = GhostAccessibilityService.getInstance()
        if (accessibilityService == null) {
            Log.e("FlickLock", "Accessibility service not enabled — cannot lock")
            return  // justLocked не ставим: сервис мёртв, попробуем позже
        }

        val success = try {
            accessibilityService.lockScreen()
        } catch (e: Exception) {
            Log.e("FlickLock", "lockScreen failed", e)
            false
        }

        if (!success) {
            Log.e("FlickLock", "lockScreen returned false — service may be dead")
            return  // не ставим justLocked: блокировка не удалась
        }

        justLocked = true

        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(VibratorManager::class.java)
                manager.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(50)
            }
        } catch (_: Exception) {}

        if (BuildConfig.DEBUG) Log.d("FlickLock", "Lock via Accessibility: true")
    }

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
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        stopListening()
        super.onDestroy()
    }
}