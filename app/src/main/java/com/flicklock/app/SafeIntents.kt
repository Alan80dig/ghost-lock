package com.flicklock.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

object SafeIntents {

    /**
     * Пытается открыть первый доступный Intent из списка.
     * Ловит ActivityNotFoundException и SecurityException (частая проблема на realme/OPPO).
     * 
     * @param intents Список интентов в порядке приоритета.
     * @return true, если удалось открыть хотя бы один.
     */
    fun startFirstAvailable(context: Context, vararg intents: Intent): Boolean {
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (e: ActivityNotFoundException) {
                FlickLog.w { "Intent not found: ${intent.action}" }
            } catch (e: SecurityException) {
                FlickLog.w { "Security exception for intent: ${intent.action}" }
            } catch (e: Exception) {
                FlickLog.e({ "Unexpected error starting intent: ${intent.action}" }, e)
            }
        }
        return false
    }

    /**
     * Открывает настройки батареи. Каскад fallback'ов для разных OEM.
     */
    fun openBatterySettings(context: Context) {
        val packageUri = Uri.parse("package:${context.packageName}")
        
        val success = startFirstAvailable(
            context,
            // 1. Прямой запрос на игнорирование оптимизации (работает на стоковом Android)
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(packageUri),
            
            // 2. Экран всех приложений с оптимизацией батареи
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            
            // 3. Страница нашего приложения в настройках (там есть раздел "Батарея")
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(packageUri),
            
            // 4. Общие настройки
            Intent(Settings.ACTION_SETTINGS)
        )

        if (!success) {
            FlickLog.e ({ "All battery settings intents failed" })
        }
    }

    /**
     * Открывает настройки Accessibility.
     */
    fun openAccessibilitySettings(context: Context) {
        val success = startFirstAvailable(
            context,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )

        if (!success) {
            FlickLog.e ({ "All accessibility settings intents failed" })
        }
    }
}