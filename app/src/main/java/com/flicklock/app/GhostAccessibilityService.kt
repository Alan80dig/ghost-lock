package com.flicklock.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class GhostAccessibilityService : AccessibilityService() {

    companion object {
        private const val CAMERA_WATCHDOG_MS = 30_000L
        private const val WATCHDOG_INTERVAL_MS = 2_000L

        @Volatile
        private var instance: GhostAccessibilityService? = null

         @Volatile
        private var sensorController: SensorController? = null
        
        fun setSensorController(controller: SensorController?) {
            sensorController = controller
        }

        @Volatile
        var isCameraOrGalleryActive: Boolean = false
            private set

        @Volatile
        var isCameraInUse: Boolean = false
            private set

        fun getInstance(): GhostAccessibilityService? = instance

        fun resetCameraFlag() {
            isCameraOrGalleryActive = false
            isCameraInUse = false
        }

        // Остановка watchdog при выключении экрана
        fun stopWatchdog() {
            instance?.watchdogHandler?.removeCallbacks(instance!!.watchdogRunnable)
            FlickLog.d { "Watchdog stopped (screen off)" }
        }

        // Запуск watchdog при включении экрана
        fun startWatchdog() {
            instance?.let { service ->
                service.watchdogHandler.removeCallbacks(service.watchdogRunnable)
                service.watchdogHandler.postDelayed(service.watchdogRunnable, WATCHDOG_INTERVAL_MS)
                FlickLog.d { "Watchdog started (screen on)" }
            }

        }
    }

    private lateinit var cameraManager: CameraManager
    private val busyCameras = mutableSetOf<String>()

    private val faceWakePackages = setOf(
        "com.bbk.facewake", "com.vivo.faceui", "com.vivo.faceunlock",
        "com.miui.face", "com.samsung.android.biometrics.app.setting",
        "com.oplus.faceunlock", "com.huawei.faceunlock", "com.hihonor.face"
    )

    @Volatile
    private var foregroundPackage: String = ""

    @Volatile
    private var lastCameraEventAt = 0L

    private val watchdogHandler = Handler(Looper.getMainLooper())
    private val watchdogRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (isCameraInUse && now - lastCameraEventAt > CAMERA_WATCHDOG_MS) {
                FlickLog.w { "Watchdog: camera stuck busy > ${CAMERA_WATCHDOG_MS}ms, force reset" }
                busyCameras.clear()
                isCameraInUse = false
            }
            // Проверяем датчики (Heartbeat)
            sensorController?.ensureAlive()
            watchdogHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    private fun isFaceWakeForeground(): Boolean {
        val pkg = foregroundPackage
        if (pkg.isEmpty()) return false
        return faceWakePackages.any { pkg.contains(it, ignoreCase = true) }
    }

    private fun recomputeCameraInUse(cameraId: String, busy: Boolean) {
        lastCameraEventAt = System.currentTimeMillis()
        val faceWake = isFaceWakeForeground()
        isCameraInUse = busyCameras.isNotEmpty() && !faceWake
        FlickLog.d { "Camera ${if (busy) "busy" else "free"}: $cameraId, foreground=$foregroundPackage, faceWake=$faceWake, isCameraInUse=$isCameraInUse" }
    }

    private val cameraAvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            busyCameras.add(cameraId)
            recomputeCameraInUse(cameraId, busy = true)
        }

        override fun onCameraAvailable(cameraId: String) {
            busyCameras.remove(cameraId)
            recomputeCameraInUse(cameraId, busy = false)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        isCameraOrGalleryActive = false

        try {
            cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            cameraManager.registerAvailabilityCallback(
                cameraAvailabilityCallback,
                Handler(Looper.getMainLooper())
            )

            lastCameraEventAt = System.currentTimeMillis()
            watchdogHandler.removeCallbacks(watchdogRunnable)
            watchdogHandler.postDelayed(watchdogRunnable, WATCHDOG_INTERVAL_MS)

            FlickLog.d { "Camera callback registered, cameras=${cameraManager.cameraIdList.toList()}" }
        } catch (e: Exception) {
            FlickLog.e({ "Failed to register camera callback" }, e)
        }

        FlickLog.d { "GhostAccessibilityService connected" }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val packageName = event.packageName?.toString() ?: return
            foregroundPackage = packageName

            if (busyCameras.isNotEmpty()) {
                val faceWake = isFaceWakeForeground()
                isCameraInUse = !faceWake
                FlickLog.d { "Foreground changed: $packageName, faceWake=$faceWake, isCameraInUse=$isCameraInUse" }
            }

            if (isSystemUiOrLauncher(packageName)) return

            isCameraOrGalleryActive = packageName.contains("camera", ignoreCase = true) ||
                    packageName.contains("gallery", ignoreCase = true) ||
                    packageName.contains("video", ignoreCase = true)

            FlickLog.d { "Window: $packageName, camera=$isCameraOrGalleryActive" }
        }
    }

    private fun isSystemUiOrLauncher(packageName: String): Boolean {
        if (packageName.contains("launcher")) {
            isCameraOrGalleryActive = false
            FlickLog.d { "Window: $packageName (Launcher), camera=false" }
            return true
        }
        return packageName == "android" ||
                packageName == "com.android.systemui" ||
                packageName.contains("upslide") ||
                packageName.contains("overlay")
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        try {
            if (::cameraManager.isInitialized) {
                cameraManager.unregisterAvailabilityCallback(cameraAvailabilityCallback)
            }
        } catch (e: Exception) {
            FlickLog.e({ "Failed to unregister camera callback" }, e)
        }
        watchdogHandler.removeCallbacks(watchdogRunnable)
        if (instance == this) instance = null
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance == this) instance = null
        return super.onUnbind(intent)
    }

    fun lockScreen(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    }
}