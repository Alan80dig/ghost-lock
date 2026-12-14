package com.flicklock.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent


class ScreenStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        FlickLog.d { "ScreenStateReceiver: received action $action" }

        when (action) {
            Intent.ACTION_USER_PRESENT,
            Intent.ACTION_BOOT_COMPLETED -> {
                try {
                    LockService.stoppedByUser = false
                    LockService.startIfPermitted(context)
                } catch (e: Exception) {
                    FlickLog.e({ "Не удалось запустить LockService из бродкаста $action" }, e)
                }
            }
        }
    }
}