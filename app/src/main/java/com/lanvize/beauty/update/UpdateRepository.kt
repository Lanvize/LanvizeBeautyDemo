package com.lanvize.beauty.update

import android.util.Log
import com.lanvize.beauty.BuildConfig
import com.lanvize.beauty.update.download.UIHandler
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Version-check data source. HTTP GET to a JSON endpoint shaped like [UpdateInfo] (`BuildConfig.UPDATE_CHECK_URL`),
 * callbacks always dispatched on the main thread.
 */
object UpdateRepository {

    private const val TAG = "UpdateRepository"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * Fetch version info. Callback null when [url] is empty or request/parse fails.
     */
    fun queryAppUpdate(onResult: (UpdateInfo?) -> Unit) {
        val appVersion = BuildConfig.VERSION_NAME
        val request = Request.Builder().url("https://data.devplay.cc/updateLanvizeApp?version=$appVersion").get().build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "queryAppUpdate: request failed", e)
                UIHandler.run { onResult(null) }
            }

            override fun onResponse(call: Call, response: Response) {
                val info = response.use {
                    if (!it.isSuccessful) {
                        Log.e(TAG, "queryAppUpdate: http ${it.code}")
                        null
                    } else {
                        it.body?.string()?.let(UpdateInfo::fromJson)
                    }
                }
                UIHandler.run { onResult(info) }
            }
        })
    }
}
