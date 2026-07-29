package com.lanvize.beauty.update.download

import android.os.Handler
import android.os.Looper

/**
 * Post download callbacks to the main thread.
 */
object UIHandler {
    private val handler = Handler(Looper.getMainLooper())

    fun run(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            handler.post(action)
        }
    }
}
