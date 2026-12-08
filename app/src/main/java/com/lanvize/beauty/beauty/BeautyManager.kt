package com.lanvize.beauty.beauty

import android.graphics.Bitmap
import android.util.Log
import android.widget.Toast
import com.lanvize.beauty.App
import com.qv.beauty.api.BeautyListener
import com.qv.beauty.api.BeautyService
import com.qv.beauty.api.color.BeautyColor
import com.qv.beauty.api.effects.BeautyEffects
import com.qv.beauty.api.face.BeautyFace
import com.qv.beauty.api.filter.BeautyFilter
import com.qv.beauty.api.makeup.BeautyMakeup
import com.qv.beauty.api.sticker.BeautySticker
import com.qv.beauty.api.style.BeautyStyle
import com.qv.beauty.api.virtual.BeautyVirtual
import com.qv.core.api.CoreConfig
import com.qv.core.api.QuickCore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Beauty SDK auth state.
 */
sealed interface AuthState {
    data object Idle : AuthState
    data object Authing : AuthState
    data object Success : AuthState
    data class Failed(val code: Int, val desc: String) : AuthState
}

/**
 * Lightweight SDK facade: engine creation, certificate auth, global beauty toggle, and sub-capability access.
 *
 * Aggregates beauty only. SDK injects ApplicationContext via `QuickContextProvider`; no explicit context on create.
 */
object BeautyManager {
    private const val TAG = "BeautyManager"
    private const val CERT_EMPTY_CODE = -1

    /**
     * Beauty I/O path (source toggle, not changed at runtime). Applies to camera and video editor:
     * - `false`: I420 buffer in/out (Camera2 ImageReader / MediaCodec Image → processI420).
     * - `true`: OES texture in/out via [BeautyService.processTexture]
     *   (Camera2 SurfaceTexture / MediaCodec Surface).
     */
    private val useTexture = true

    private val _authState = MutableStateFlow<AuthState>(AuthState.Idle)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    /** Whether camera and video editor use OES texture I/O instead of I420 buffer. */
    fun useTexture(): Boolean = useTexture

    private val beautyListener = object : BeautyListener {
        override fun onError(code: Int, desc: String) {
            Toast.makeText(App.getContext(), desc, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Create engine and obtain beauty service. Idempotent on repeat calls.
     */
    fun init() {
        QuickCore.instance.create(CoreConfig(BeautyConfig.sdkAppId))
        getBeautyService().addListener(beautyListener)
        certificateAuth { getBeautyService().setBeautyEnable(true) }
    }


    fun getBeautyService(): BeautyService {
        return QuickCore.instance.getService(BeautyService::class.java)
    }


    /**
     * Certificate auth. Blank certificate goes straight to [AuthState.Failed] without calling init.
     */
    fun certificateAuth(onEnable: () -> Unit) {
        val cert = BeautyConfig.beautyCertificate
        if (cert.isBlank()) {
            Log.w(TAG, "beauty certificate is blank, skip auth")
            // Leave desc empty so UI falls back to stringResource (camera_auth_failed / editor_auth_failed)
            _authState.value = AuthState.Failed(CERT_EMPTY_CODE, "")
            return
        }

        _authState.value = AuthState.Authing
        getBeautyService().init(cert) { isLocalResult, isSuccess, code, desc ->
            Log.d(TAG, "auth callback -> local:$isLocalResult success:$isSuccess code:$code desc:$desc")
            _authState.value = reduceAuthResult(isSuccess, code, desc)
            if (isLocalResult && isSuccess) onEnable()
        }
    }

    fun setBeautyEnable(enable: Boolean) {
        getBeautyService().setBeautyEnable(enable)
    }

    fun isBeautyEnable(): Boolean = getBeautyService().isBeautyEnable()

    /**
     * Reset every beauty capability to its default state (SDK [BeautyService.resetAll], i.e. each module's
     * `reset()`). Does not change capability enable switches.
     */
    fun resetAll() {
        getBeautyService().resetAll()
    }

    /**
     * Release beauty rendering resources (SDK [BeautyService.release]). Call when leaving a beauty page, after
     * camera/preview teardown; the service stays initialized and lazily re-creates resources on next use.
     */
    fun release() {
        getBeautyService().release()
    }

    fun face(): BeautyFace = getBeautyService().beautyFace()
    fun filter(): BeautyFilter = getBeautyService().beautyFilter()
    fun style(): BeautyStyle = getBeautyService().beautyStyle()
    fun effects(): BeautyEffects = getBeautyService().beautyEffects()
    fun makeup(): BeautyMakeup = getBeautyService().beautyMakeup()
    fun color(): BeautyColor = getBeautyService().beautyColor()
    fun virtual(): BeautyVirtual = getBeautyService().beautyVirtual()

    /**
     * Sticker capability (face-tracking stickers). Requires network auth + on-demand assets;
     * list is async and selection may download before taking effect.
     */
    fun sticker(): BeautySticker = getBeautyService().beautySticker()

    /**
     * Static image beauty: delegates to [BeautyService.processBitmap].
     *
     * Returns null when auth fails; caller should fall back to the original (editor R10).
     * Parameters come from the same `beautyXxx()` sub-capabilities (shared singleton with camera).
     */
    fun processBitmap(bitmap: Bitmap): Bitmap? = getBeautyService().processBitmap(bitmap)


    fun addListener(listener: BeautyListener) {
        getBeautyService().addListener(listener)
    }

    fun removeListener(listener: BeautyListener) {
        getBeautyService().removeListener(listener)
    }

    /**
     * Pure function: reduce auth callback to [AuthState] for JVM unit tests.
     */
    fun reduceAuthResult(isSuccess: Boolean, code: Int, desc: String): AuthState =
        if (isSuccess) AuthState.Success else AuthState.Failed(code, desc)
}
