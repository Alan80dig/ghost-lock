package com.flicklock.app

import android.util.Log

object FlickLog {
    @PublishedApi
    internal const val TAG = "FlickLock"

    inline fun d(message: () -> String) {
        if (BuildConfig.DEBUG) Log.d(TAG, message())
    }

    inline fun w(message: () -> String) {
        if (BuildConfig.DEBUG) Log.w(TAG, message())
    }

    inline fun e(message: () -> String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) Log.e(TAG, message(), throwable)
    }
}

fun Float.round(decimals: Int = 1): String {
    return "%.${decimals}f".format(this)
}