package com.lanvize.beauty.ui.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.opengl.GLSurfaceView
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.outlined.FlipCameraIos
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.AuthState
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.render.BeautyRenderer
import com.lanvize.beauty.render.TextureBeautyRenderer
import com.lanvize.beauty.ui.beauty.BeautyEntryBar
import com.lanvize.beauty.ui.common.debouncedClickable
import com.lanvize.beauty.ui.common.rememberDebouncedClick
import com.lanvize.beauty.ui.beauty.BeautyPanel
import com.qv.beauty.api.style.BeautyStyleType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Delay before opening the camera after entering (ms), aligned with nav transition `NAV_ANIM_MS` to avoid competing with animation on the main thread. */
private const val CAMERA_OPEN_DELAY_MS = 300L

/**
 * Beauty camera main screen: GL live preview + top bar (back/flip) + bottom toolbar + center shutter + beauty panel.
 *
 * I/O path is selected by [BeautyManager.useTexture]:
 * - false: Camera2 ImageReader → I420 buffer in/out ([BeautyRenderer]).
 * - true: Camera2 SurfaceTexture → OES texture in/out ([TextureBeautyRenderer]).
 *
 * Supports deep-link args: [initialPanel] opens a panel on entry (null = no auto-open, R4a),
 * [initialStyle] pre-selects a style in the style panel. Deep-link side effects guarded by one-time consumption + permission gate (KTD#2).
 */
@Composable
fun BeautyCameraScreen(
    onBack: () -> Unit,
    initialPanel: BeautyConfig.PanelTab? = null,
    initialStyle: BeautyStyleType? = null,
    viewModel: BeautyCameraViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val panel by viewModel.panel.collectAsState()
    val authState by viewModel.authState.collectAsState()
    val useTexture = BeautyManager.useTexture()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    // Track whether a system permission request was launched: distinguishes first/re-promptable vs permanently denied
    var permissionRequested by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    // Grant permission: show dialog if possible; if permanently denied, open app settings so the button still does something
    val requestCameraPermission: () -> Unit = {
        val activity = context.findActivity()
        val canShowDialog = !permissionRequested ||
            (activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA))
        if (canShowDialog) {
            permissionRequested = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        } else {
            context.openAppSettings()
        }
    }

    DisposableEffect(Unit) {
        if (!hasCameraPermission) {
            permissionRequested = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
        onDispose { }
    }

    // Re-check permission when returning from app settings so preview resumes without re-entering the page
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Hydrate UiState from SDK on camera entry (KTD#5): retry as auth state changes to keep UI in sync after nav re-entry
    LaunchedEffect(authState) {
        viewModel.hydrateFromSdk()
    }

    // Deep-link side effects: one-time consumption (rememberSaveable survives rotation/process restore) + permission gate
    var deepLinkConsumed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(hasCameraPermission, initialPanel, initialStyle) {
        if (!deepLinkConsumed && hasCameraPermission && initialPanel != null) {
            viewModel.openPanel(initialPanel)
            if (initialPanel == BeautyConfig.PanelTab.Style && initialStyle != null) {
                viewModel.selectStyle(initialStyle)
            }
            deepLinkConsumed = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (hasCameraPermission) {
            CameraPreview(
                modifier = if (BeautyRenderer.isCameraFullScreen) {
                    Modifier
                } else {
                    Modifier.align(Alignment.Center)
                },
            )
        } else {
            PermissionRequest(
                modifier = Modifier.align(Alignment.Center),
                onRequest = requestCameraPermission,
            )
        }

        // Transparent scrim over preview when panel is open → tap collapses panel.
        // Placed before TopBar so top buttons stay clickable; panel draws above and won't dismiss on panel taps.
        if (panel.visible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { viewModel.closePanel() })
                    },
            )
        }

        TopBar(
            onBack = onBack,
            onFlip = {
                if (useTexture) TextureBeautyRenderer.switchCamera() else BeautyRenderer.switchCamera()
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
        )

        AuthBanner(
            authState = authState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 64.dp),
        )

        // Shutter flash: full-screen white flash on capture, then quick fade-out
        val flashAlpha = remember { Animatable(0f) }
        val flashScope = rememberCoroutineScope()
        val shutter: @Composable () -> Unit = {
            ShutterButton(enabled = hasCameraPermission) {
                if (useTexture) {
                    TextureBeautyRenderer.takePhoto(context.applicationContext)
                } else {
                    BeautyRenderer.takePhoto(context.applicationContext)
                }
                flashScope.launch {
                    flashAlpha.snapTo(0.85f)
                    flashAlpha.animateTo(0f, animationSpec = tween(durationMillis = 280))
                }
            }
        }

        // Bottom panel/entry bar switch: AnimatedContent slide up+fade in / slide down+fade out,
        // smooth height transition to avoid abrupt collapse (same as editor screens).
        AnimatedContent(
            targetState = panel.visible,
            transitionSpec = {
                (
                    (slideInVertically(animationSpec = tween(300)) { it } + fadeIn(tween(260))) togetherWith
                        (slideOutVertically(animationSpec = tween(300)) { it } + fadeOut(tween(180)))
                ).using(SizeTransform(clip = false) { _, _ -> tween(300) })
            },
            modifier = Modifier.align(Alignment.BottomCenter),
            label = "cameraBottomBar",
        ) { visible ->
            if (visible) {
                BeautyPanel(
                    state = panel,
                    entry = BeautyConfig.entryOf(panel.tab),
                    controller = viewModel,
                    onCollapse = viewModel::closePanel,
                    center = shutter,
                    trailing = { CompareButton(useTexture = useTexture) },
                )
            } else {
                BeautyEntryBar(
                    onOpenPanel = viewModel::openPanel,
                    center = shutter,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Shutter flash overlay on top; visible only during flash (alpha=0 is fully transparent and non-interactive)
        if (flashAlpha.value > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(flashAlpha.value)
                    .background(Color.White),
            )
        }
    }
}

@Composable
private fun CameraPreview(modifier: Modifier = Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var aspectRatio by remember { mutableFloatStateOf(9f / 16f) }
    var glView by remember { mutableStateOf<GLSurfaceView?>(null) }

    // Full screen: GLSurfaceView fills screen; I420Renderer center-crops (no distortion).
    // Non-full screen: center frame by camera aspect ratio (legacy letterboxing).
    val previewModifier = if (BeautyRenderer.isCameraFullScreen) {
        modifier.fillMaxSize()
    } else {
        modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
    }

    val useTexture = BeautyManager.useTexture()

    AndroidView(
        modifier = previewModifier,
        factory = { ctx ->
            GLSurfaceView(ctx).also { view ->
                if (useTexture) TextureBeautyRenderer.init(view) else BeautyRenderer.init(view)
                glView = view
            }
        },
    )

    // Open camera after nav transition ends so camera/GL init doesn't compete with enter animation on the main thread
    LaunchedEffect(glView) {
        val view = glView ?: return@LaunchedEffect
        delay(CAMERA_OPEN_DELAY_MS)
        val onOpen: (Int, Int) -> Unit = { w, h ->
            if (w > 0 && h > 0) {
                view.post { aspectRatio = w.toFloat() / h.toFloat() }
            }
        }
        if (useTexture) {
            TextureBeautyRenderer.openCamera(onOpen)
        } else {
            BeautyRenderer.openCamera(onOpen)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    if (useTexture) TextureBeautyRenderer.resume() else BeautyRenderer.resume()
                }
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    if (useTexture) TextureBeautyRenderer.pause() else BeautyRenderer.pause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (useTexture) TextureBeautyRenderer.closeCamera() else BeautyRenderer.closeCamera()
            // Camera stopped: release beauty rendering resources (SDK demo releases on leaving the beauty page)
            BeautyManager.release()
        }
    }
}

/** Unwraps Compose [Context] to find the host [Activity] (required for `shouldShowRequestPermissionRationale`). */
private fun Context.findActivity(): Activity? {
    var ctx: Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/** Opens this app's system settings detail page for manually enabling permanently denied permissions. */
private fun Context.openAppSettings() {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    startActivity(intent)
}

@Composable
private fun PermissionRequest(modifier: Modifier = Modifier, onRequest: () -> Unit) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.camera_permission_title),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = rememberDebouncedClick(onClick = onRequest)) { Text(stringResource(R.string.camera_permission_grant)) }
    }
}

@Composable
private fun TopBar(onBack: () -> Unit, onFlip: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Color(0x66000000))
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.debouncedClickable(onClick = onBack).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBackIos, contentDescription = stringResource(R.string.common_back), tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(2.dp))
            Text(stringResource(R.string.common_back), color = Color.White)
        }
        Row(
            modifier = Modifier.debouncedClickable(onClick = onFlip).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.FlipCameraIos, contentDescription = stringResource(R.string.camera_flip), tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.camera_flip), color = Color.White)
        }
    }
}

@Composable
private fun ShutterButton(enabled: Boolean, onShutter: () -> Unit) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .border(3.dp, Color.White, CircleShape)
            .padding(4.dp)
            .background(if (enabled) Color.White else Color.Gray, CircleShape)
            .debouncedClickable(enabled = enabled, onClick = onShutter),
    )
}

/** Long-press compare: disable all beauty (render raw frames) while pressed, restore settings when released. */
@Composable
private fun CompareButton(useTexture: Boolean) {
    Icon(
        Icons.Filled.Compare,
        contentDescription = stringResource(R.string.common_compare),
        tint = Color.White,
        modifier = Modifier
            .size(24.dp)
            .pointerInput(useTexture) {
                detectTapGestures(onPress = {
                    if (useTexture) {
                        TextureBeautyRenderer.setComparing(true)
                    } else {
                        BeautyRenderer.setComparing(true)
                    }
                    tryAwaitRelease()
                    if (useTexture) {
                        TextureBeautyRenderer.setComparing(false)
                    } else {
                        BeautyRenderer.setComparing(false)
                    }
                })
            },
    )
}

@Composable
private fun AuthBanner(authState: AuthState, modifier: Modifier = Modifier) {
    when (authState) {
        is AuthState.Authing -> Row(
            modifier = modifier
                .background(Color(0x88000000))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.camera_auth_authing), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }

        is AuthState.Failed -> Text(
            text = authState.desc.ifBlank { stringResource(R.string.camera_auth_failed) },
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            modifier = modifier
                .background(Color(0x88AA3333))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )

        else -> Unit
    }
}
