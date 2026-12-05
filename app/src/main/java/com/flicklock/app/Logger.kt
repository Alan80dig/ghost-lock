package com.flicklock.app

import android.util.Log

object FlickLog {
    // Добавил @PublishedApi, чтобы inline-функции могли к нему обращаться
    @PublishedApi
    internal const val TAG = "FlickLock"

    inline fun d(message: () -> String) {
        if (BuildConfig.DEBUG) Log.d(TAG, message())
    }

    inline fun w(message: () -> String) {
        if (BuildConfig.DEBUG) Log.w(TAG, message())
    }

    inline fun e(message: () -> String, throwable: Throwable? = null) {
        Log.e(TAG, message(), throwable)
    }
}

// Вынес extension-функцию из объекта FlickLog на уровень пакета, 
// чтобы она была видна во всех файлах без импорта
fun Float.round(decimals: Int = 1): String {
    return "%.${decimals}f".format(this)
}