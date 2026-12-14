package com.flicklock.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.*
import androidx.core.content.ContextCompat

class SensorController(
    private val context: Context,
    private val onLockRequested: () -> Boolean
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val detector = GestureDetector(context)
    
    private var sensorThread: HandlerThread? = null
    private var sensorHandler: Handler? = null

    private var proximitySensor: Sensor? = null
    private var proximityMaxRange = 5f

    private var isListening = false
    @Volatile private var isProximityNear = false
    @Volatile private var justLocked = false
    @Volatile private var isPortrait = true

    private var screenOnTimeMs = 0L
    private var lastGestureTimeMs = 0L
    @Volatile
    private var lastAccelEventTimeMs = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val resetJustLockedRunnable = Runnable {
        if (justLocked) {
            justLocked = false
            FlickLog.w { "justLocked timeout — force reset" }
        }
    }

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(VibratorManager::class.java)
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    companion object {
        private const val DEBOUNCE_MS = 750L
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    FlickLog.d { "SCREEN_OFF — stop sensors" }
                    mainHandler.removeCallbacks(resetJustLockedRunnable)
                    GhostAccessibilityService.resetCameraFlag()
                    GhostAccessibilityService.stopWatchdog()
                    justLocked = false
                    stopListening()
                }
                 Intent.ACTION_SCREEN_ON -> {
                    FlickLog.d { "SCREEN_ON — start sensors" }
                    screenOnTimeMs = SystemClock.elapsedRealtime()
                    
                    GhostAccessibilityService.startWatchdog()
                    
                    if (!justLocked) startListening()
                    
                    // Контрольная проверка через 1 секунду
                    // Если за это время не было событий от акселерометра — перезапускаем
                    mainHandler.postDelayed({
                        if (isListening) {
                            val timeSinceLastEvent = SystemClock.elapsedRealtime() - lastAccelEventTimeMs
                            if (lastAccelEventTimeMs < screenOnTimeMs && timeSinceLastEvent > 1000L) {
                                FlickLog.w { "No sensor events 1s after SCREEN_ON! Force restart..." }
                                ensureAlive()
                            }
                        }
                    }, 1000L)
                }
            }
        }
    }

    fun start() {
        sensorThread = HandlerThread("FlickSensorThread", Process.THREAD_PRIORITY_BACKGROUND).apply {
            start()
            sensorHandler = Handler(looper)
        }

        updateOrientation(context.resources.configuration)

        val prefs = context.getSharedPreferences("ghost_prefs", Context.MODE_PRIVATE)
        detector.updateTwistSensitivity(prefs.getInt("sensitivity_twist", 50))

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(screenReceiver, filter)
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isInteractive) {
            screenOnTimeMs = SystemClock.elapsedRealtime()
            startListening()
        }
    }

    fun stop() {
        mainHandler.removeCallbacks(resetJustLockedRunnable)
        try { context.unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        stopListening()
        sensorThread?.quitSafely()
        sensorThread = null
        sensorHandler = null
    }

    fun updateOrientation(newConfig: Configuration) {
        isPortrait = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
    }

    fun updateTwistSensitivity(level: Int) {
        detector.updateTwistSensitivity(level)
    }

    private fun startListening() {
        if (isListening) return

        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        
        // Безопасное получение максимального диапазона (фикс для Xiaomi/Samsung)
        proximityMaxRange = proximitySensor?.maximumRange ?: 5f

        proximitySensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, sensorHandler)
        }
        sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME, sensorHandler)

        detector.startCallMonitoring()
        detector.resetCooldown()
        detector.onScreenOn()
        isListening = true
        justLocked = false
        // Сбрасываем время последнего события
        lastAccelEventTimeMs = SystemClock.elapsedRealtime()
    }

    private fun stopListening() {
        if (!isListening) return
        sensorManager.unregisterListener(this)
        detector.stopCallMonitoring()
        detector.clear()
        isListening = false
    }

    /**
     * Вызывается из Watchdog (GhostAccessibilityService) раз в 2 секунды.
     * Проверяет, не «залип» ли датчик (HAL-слой OEM).
     */
    fun ensureAlive() {
        if (!isListening) return

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return // Экран выключен, не проверяем

        val now = SystemClock.elapsedRealtime()
        val timeSinceLastEvent = now - lastAccelEventTimeMs

        // Если экран включен, а событий от акселерометра нет более 1.5 секунд —
        // значит, HAL-слой «зажал» датчик. Перерегистрируем слушатель.
        if (lastAccelEventTimeMs > 0L && timeSinceLastEvent > 1500L) {
            FlickLog.w { "Sensor stuck! Last event was ${timeSinceLastEvent}ms ago. Re-registering..." }
            
            // Принудительно перезапускаем слушатель
            sensorManager.unregisterListener(this)
            isProximityNear = false // Сбрасываем на всякий случай
            
            val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (accel != null) {
                sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME, sensorHandler)
            }
            val proximity = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
            if (proximity != null) {
                sensorManager.registerListener(this, proximity, SensorManager.SENSOR_DELAY_NORMAL, sensorHandler)
            }
            
            // Обновляем время, чтобы не спамить перезапусками
            lastAccelEventTimeMs = now
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!isListening) return

        if (event.sensor.type == Sensor.TYPE_PROXIMITY) {
            // Правильное сравнение с maximumRange
            isProximityNear = event.values[0] < proximityMaxRange
            return
        }

        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return

        // Быстрые отсечки ДО любой математики
        if (isProximityNear || justLocked) return

        val now = SystemClock.elapsedRealtime()
        if (now - screenOnTimeMs < 500L) return
        if (now - lastGestureTimeMs < DEBOUNCE_MS) return

        // Обновляем время последнего события от акселерометра
        lastAccelEventTimeMs = now
        

        val gesture = detector.onSensorChanged(
            ax = event.values[0],
            ay = event.values[1],
            az = event.values[2],
            isPortrait = isPortrait,
            timestampNs = event.timestamp
        )

        if (gesture != null) {
            lastGestureTimeMs = now
            triggerLock()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun triggerLock() {
        if (justLocked) return

        val success = try {
            onLockRequested()
        } catch (e: Exception) {
            FlickLog.e({ "lockScreen failed" }, e)
            false
        }

        if (!success) return

        justLocked = true
        mainHandler.removeCallbacks(resetJustLockedRunnable)
        mainHandler.postDelayed(resetJustLockedRunnable, 3000L)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(50)
            }
        } catch (_: Exception) {}
    }
}