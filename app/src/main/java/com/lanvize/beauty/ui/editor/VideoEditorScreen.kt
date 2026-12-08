package com.lanvize.beauty.ui.editor

import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.AuthState
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.render.I420Renderer
import com.lanvize.beauty.render.TextureRenderer
import com.lanvize.beauty.ui.beauty.BeautyEntryBar
import com.lanvize.beauty.ui.beauty.BeautyPanel
import com.lanvize.beauty.ui.common.debouncedClickable

private val EditorBg = Color(0xFF101014)
private val EditorText = Color(0xFFEDEDF2)

/**
 * Video editor screen: top bar (back/gallery) + center GLSurfaceView live beauty preview (looping) +
 * bottom entry bar / shared [BeautyPanel] (circular save=export centered). Dark theme.
 *
 * I/O path follows [BeautyManager.useTexture]:
 * - false: MediaCodec Image → I420 buffer → [I420Renderer].
 * - true: MediaCodec → SurfaceTexture (OES) → processTexture on the GL thread.
 * Save re-encodes with the same path and writes to the gallery.
 */
@Composable
fun VideoEditorScreen(
    uri: Uri?,
    onBack: () -> Unit,
    onPickAnother: () -> Unit,
    viewModel: VideoEditorViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val panel by viewModel.panel.collectAsState()
    val authState by viewModel.authState.collectAsState()
    val previewSize by viewModel.previewSize.collectAsState()
    val exportState by viewModel.exportState.collectAsState()

    val useTexture = BeautyManager.useTexture()
    var glView by remember { mutableStateOf<GLSurfaceView?>(null) }
    var decodeSurface by remember { mutableStateOf<Surface?>(null) }
    val bufferRenderer = remember { I420Renderer(fullScreenCrop = false) }
    val textureRenderer = remember {
        TextureRenderer(
            fullScreenCrop = false,
            onSurfaceReady = { st, _, _ ->
                val surface = Surface(st)
                st.setOnFrameAvailableListener {
                    viewModel.notifySurfaceFrame()
                    if (!viewModel.isExporting()) {
                        glView?.requestRender()
                    }
                }
                Handler(Looper.getMainLooper()).post {
                    viewModel.stopPreview()
                    decodeSurface?.release()
                    decodeSurface = surface
                }
            },
            onProcessFrame = { oesId, matrix -> viewModel.textureProcessor.processPreview(oesId, matrix) },
        )
    }

    // Start preview. Texture waits for SurfaceTexture; buffer pushes I420 to the GL renderer.
    val beginPreview = rememberUpdatedState {
        val view = glView
        if (view == null || uri == null) return@rememberUpdatedState
        if (useTexture) {
            val surface = decodeSurface
            if (surface != null && surface.isValid) {
                viewModel.startPreview(context, uri, surface, view, textureRenderer)
            }
        } else {
            viewModel.startPreview(context, uri) { data, w, h ->
                bufferRenderer.updateData(data, w, h)
                view.requestRender()
            }
        }
    }

    LaunchedEffect(uri, glView, decodeSurface) { beginPreview.value() }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    glView?.onResume()
                    beginPreview.value()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.stopPreview()
                    glView?.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopPreview()
            decodeSurface?.release()
            decodeSurface = null
            if (useTexture) {
                glView?.queueEvent { textureRenderer.releaseGl() }
            }
            // Preview and GL teardown done: release beauty rendering resources (SDK demo releases on leaving the page)
            BeautyManager.release()
        }
    }

    // Show export result toast and reset state
    LaunchedEffect(exportState) {
        when (val s = exportState) {
            is ExportState.Done -> {
                Toast.makeText(context, context.getString(R.string.editor_saved_to_gallery), Toast.LENGTH_SHORT).show()
                viewModel.consumeExportResult()
            }
            is ExportState.Error -> {
                Toast.makeText(context, context.getString(R.string.editor_export_failed, s.message), Toast.LENGTH_SHORT).show()
                viewModel.consumeExportResult()
            }
            else -> Unit
        }
    }

    val exporting = exportState is ExportState.Exporting
    val onSave: () -> Unit = { if (!exporting) viewModel.export() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(EditorBg),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    // SurfaceView ignores parent clip; clip overflow when portrait video scales up
                    .clipToBounds()
                    // When panel is open, tap empty preview area to collapse (same as photo editor)
                    .then(
                        if (panel.visible) {
                            Modifier.pointerInput(Unit) {
                                detectTapGestures(onTap = { viewModel.closePanel() })
                            }
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                // GLSurfaceView fills the preview area; aspect-fit is done entirely in GL:
                // when rotation swaps width/height, viewport stays fixed and new frames draw at the final ratio immediately,
                // avoiding the "shrink then restore" transition from Compose layout resize.
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        GLSurfaceView(ctx).also { view ->
                            view.setEGLContextClientVersion(3)
                            view.setEGLConfigChooser(false)
                            if (useTexture) {
                                view.setPreserveEGLContextOnPause(true)
                                view.setRenderer(textureRenderer)
                            } else {
                                view.setRenderer(bufferRenderer)
                            }
                            view.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                            glView = view
                        }
                    },
                )

                if (previewSize == null) {
                    CircularProgressIndicator(color = Color.White)
                }

                if (authState is AuthState.Failed) {
                    Text(
                        text = stringResource(R.string.editor_auth_failed),
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 56.dp)
                            .background(Color(0xAA000000))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            AnimatedContent(
                targetState = panel.visible,
                transitionSpec = {
                    (
                        (slideInVertically(animationSpec = tween(300)) { it } + fadeIn(tween(260))) togetherWith
                            (slideOutVertically(animationSpec = tween(300)) { it } + fadeOut(tween(180)))
                    ).using(SizeTransform(clip = false) { _, _ -> tween(300) })
                },
                contentAlignment = Alignment.BottomCenter,
                label = "videoEditorBottomBar",
            ) { visible ->
                if (visible) {
                    BeautyPanel(
                        state = panel,
                        entry = BeautyConfig.entryOf(panel.tab),
                        controller = viewModel,
                        onCollapse = viewModel::closePanel,
                        center = { SaveButton(onSave) },
                        trailing = { CompareButton(viewModel) },
                    )
                } else {
                    BeautyEntryBar(
                        onOpenPanel = viewModel::openPanel,
                        center = { SaveButton(onSave) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Top bar floats over video (no layout slot, does not clip the frame)
        EditorTopBar(
            onBack = onBack,
            onPickAnother = onPickAnother,
            onRotate = viewModel::rotate,
            onFlip = viewModel::flip,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
        )

        // Export progress overlay: block interaction and show percentage during export
        if (exportState is ExportState.Exporting) {
            val progress = (exportState as ExportState.Exporting).progress
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC000000))
                    // Consume touches to block underlying panel interaction (no ripple)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    Spacer(Modifier.size(16.dp))
                    Text(stringResource(R.string.editor_export_progress, (progress * 100).toInt()), color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun EditorTopBar(
    onBack: () -> Unit,
    onPickAnother: () -> Unit,
    onRotate: () -> Unit,
    onFlip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            // Semi-transparent background so video shows through (floating look)
            .background(Color(0x66000000))
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconTextButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), onBack)
        IconTextButton(Icons.Filled.PhotoLibrary, stringResource(R.string.editor_gallery), onPickAnother)
        IconTextButton(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.editor_rotate), onRotate)
        IconTextButton(Icons.Filled.Flip, stringResource(R.string.editor_flip), onFlip)
    }
}

@Composable
private fun IconTextButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .debouncedClickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label, tint = EditorText, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = EditorText)
    }
}

@Composable
private fun SaveButton(onSave: () -> Unit) {
    Image(
        painter = painterResource(R.drawable.ic_detail_beauty_down),
        contentDescription = stringResource(R.string.editor_save_cd),
        modifier = Modifier
            .size(52.dp)
            .debouncedClickable(onClick = onSave),
    )
}

/** Long-press compare: show original frame while pressed, return to beautified when released. */
@Composable
private fun CompareButton(viewModel: VideoEditorViewModel) {
    Icon(
        Icons.Filled.Compare,
        contentDescription = stringResource(R.string.common_compare),
        tint = Color.White,
        modifier = Modifier
            .size(24.dp)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        viewModel.setComparing(true)
                        tryAwaitRelease()
                        viewModel.setComparing(false)
                    },
                )
            },
    )
}
