package com.lanvize.beauty.render

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.view.Surface

/**
 * Shared-context EGL window for a MediaCodec encoder input [Surface].
 *
 * Must be created / used on the GL thread that already has a current context
 * (GLSurfaceView renderer thread) so processTexture output textures stay valid.
 */
class VideoEncodeEgl {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var encoderSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewDraw: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewRead: EGLSurface = EGL14.EGL_NO_SURFACE

    fun attach(encoderInput: Surface) {
        display = EGL14.eglGetCurrentDisplay()
        context = EGL14.eglGetCurrentContext()
        previewDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        previewRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        require(display != EGL14.EGL_NO_DISPLAY && context != EGL14.EGL_NO_CONTEXT) {
            "VideoEncodeEgl.attach requires a current EGL context"
        }
        val config = currentConfig(display, context)
        encoderSurface = EGL14.eglCreateWindowSurface(
            display,
            config,
            encoderInput,
            intArrayOf(EGL14.EGL_NONE),
            0,
        )
        require(encoderSurface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed for encoder" }
    }

    fun makeEncoderCurrent() {
        if (!EGL14.eglMakeCurrent(display, encoderSurface, encoderSurface, context)) {
            throw IllegalStateException("eglMakeCurrent encoder failed")
        }
    }

    fun restorePreview() {
        if (previewDraw == EGL14.EGL_NO_SURFACE) return
        EGL14.eglMakeCurrent(display, previewDraw, previewRead, context)
    }

    fun setPresentationTimeNs(nsecs: Long) {
        EGLExt.eglPresentationTimeANDROID(display, encoderSurface, nsecs)
    }

    fun swapBuffers(): Boolean = EGL14.eglSwapBuffers(display, encoderSurface)

    fun release() {
        if (display != EGL14.EGL_NO_DISPLAY && encoderSurface != EGL14.EGL_NO_SURFACE) {
            runCatching { restorePreview() }
            EGL14.eglDestroySurface(display, encoderSurface)
        }
        encoderSurface = EGL14.EGL_NO_SURFACE
        display = EGL14.EGL_NO_DISPLAY
        context = EGL14.EGL_NO_CONTEXT
        previewDraw = EGL14.EGL_NO_SURFACE
        previewRead = EGL14.EGL_NO_SURFACE
    }

    private fun currentConfig(display: EGLDisplay, context: EGLContext): EGLConfig {
        val id = IntArray(1)
        EGL14.eglQueryContext(display, context, EGL14.EGL_CONFIG_ID, id, 0)
        val attribs = intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        val ok = EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0)
        val config = configs[0]
        require(ok && num[0] > 0 && config != null) { "Failed to query current EGLConfig" }
        return config
    }
}
