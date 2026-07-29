package com.lanvize.beauty

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.utils.AppCrashHandler


class App : Application() {

    companion object {
        @SuppressLint("StaticFieldLeak")
        private lateinit var context: Context

        @JvmStatic
        fun getContext() = context
    }


    override fun onCreate() {
        super.onCreate()
        context = this

        AppCrashHandler.init(this)

        // Process-wide beauty engine init and certificate auth
        BeautyManager.init()
    }


}