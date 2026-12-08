package com.lanvize.beauty.ui.editor

import android.net.Uri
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
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.AuthState
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.beauty.BeautyManager
import com.lanvize.beauty.ui.beauty.BeautyEntryBar
import com.lanvize.beauty.ui.beauty.BeautyPanel
import com.lanvize.beauty.ui.common.debouncedClickable
import kotlinx.coroutines.launch

private val EditorBg = Color(0xFF101014)
private val EditorBarBg = Color(0xFF18181E)
private val EditorText = Color(0xFFEDEDF2)

/**
 * Photo editor screen (design-aligned): top bar (back/gallery/rotate/flip icon+label) + static image preview +
 * bottom entry bar / shared [BeautyPanel] (circular save centered, collapse arrow). Dark theme.
 */
@Composable
fun PhotoEditorScreen(
    uri: Uri?,
    onBack: () -> Unit,
    onPickAnother: () -> Unit,
    viewModel: PhotoEditorViewModel = viewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val panel by viewModel.panel.collectAsState()
    val displayBitmap by viewModel.displayBitmap.collectAsState()
    val sourceBitmap by viewModel.sourceBitmapState.collectAsState()
    val imageState by viewModel.imageState.collectAsState()
    val authState by viewModel.authState.collectAsState()
    val comparing by viewModel.comparing.collectAsState()

    // Leaving the editor: release beauty rendering resources (SDK demo releases on leaving the beauty page)
    DisposableEffect(Unit) {
        onDispose { BeautyManager.release() }
    }

    LaunchedEffect(uri) {
        if (uri != null) viewModel.loadImage(context, uri)
    }

    val onSave: () -> Unit = {
        scope.launch {
            val ok = viewModel.saveToGallery(context)
            Toast.makeText(context, if (ok) context.getString(R.string.editor_saved_to_gallery) else context.getString(R.string.editor_save_failed), Toast.LENGTH_SHORT).show()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(EditorBg),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            EditorTopBar(
                onBack = onBack,
                onPickAnother = onPickAnother,
                onRotate = viewModel::rotate,
                onFlip = viewModel::flip,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    // When the panel is open, tap empty preview area to collapse it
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
                when (imageState) {
                    EditorImageState.Loading -> CircularProgressIndicator(color = Color.White)
                    EditorImageState.Failed -> Text(stringResource(R.string.editor_decode_failed), color = Color.White)
                    EditorImageState.Ready -> {
                        val shown = (if (comparing) sourceBitmap else displayBitmap) ?: displayBitmap
                        if (shown != null) {
                            Image(
                                bitmap = shown.asImageBitmap(),
                                contentDescription = stringResource(R.string.editor_preview_cd),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().padding(8.dp),
                            )
                        }
                    }
                }

                if (authState is AuthState.Failed) {
                    Text(
                        text = stringResource(R.string.editor_auth_failed),
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                            .background(Color(0xAA000000))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            // Bottom: shared panel when open, entry bar otherwise.
            // AnimatedContent SizeTransform smooths height changes so the weighted image area
            // moves up smoothly; content slides in/fades for a nicer transition.
            AnimatedContent(
                targetState = panel.visible,
                transitionSpec = {
                    (
                        (slideInVertically(animationSpec = tween(300)) { it } + fadeIn(tween(260))) togetherWith
                            (slideOutVertically(animationSpec = tween(300)) { it } + fadeOut(tween(180)))
                    ).using(SizeTransform(clip = false) { _, _ -> tween(300) })
                },
                contentAlignment = Alignment.BottomCenter,
                label = "editorBottomBar",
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
    }
}

@Composable
private fun EditorTopBar(
    onBack: () -> Unit,
    onPickAnother: () -> Unit,
    onRotate: () -> Unit,
    onFlip: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(EditorBarBg)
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

/** Long-press compare: show original while pressed, return to beautified when released. */
@Composable
private fun CompareButton(viewModel: PhotoEditorViewModel) {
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
