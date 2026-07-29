package com.lanvize.beauty.utils

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log

/**
 * Uncaught crash handler.
 */
@SuppressLint("StaticFieldLeak")
object AppCrashHandler : Thread.UncaughtExceptionHandler {
    private const val TAG = "AppCrashHandler"
    private var mContext: Context? = null
    private var defaultHandler: Thread.UncaughtExceptionHandler? = null

    /**
     * Initialize handler.
     *
     * @param context
     */
    fun init(context: Context) {
        mContext = context.applicationContext
        defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    override fun uncaughtException(thread: Thread, ex: Throwable) {
        // Log error to console
        Log.e(TAG, "AppCrashHandler:" + ex.message, ex)
        defaultHandler?.uncaughtException(thread, ex)
    }
}