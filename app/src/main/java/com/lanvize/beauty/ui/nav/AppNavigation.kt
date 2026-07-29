package com.lanvize.beauty.ui.nav

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.ui.camera.BeautyCameraScreen
import com.lanvize.beauty.ui.editor.PhotoEditorScreen
import com.lanvize.beauty.ui.editor.VideoEditorScreen
import com.lanvize.beauty.ui.home.HomeScreen
import com.lanvize.beauty.ui.theme.LanvizeBeautyDemoTheme
import com.lanvize.beauty.update.UpdateManager
import com.lanvize.beauty.update.ui.UpdateDialog
import com.qv.beauty.api.style.BeautyStyleType

/**
 * Route and argument keys. Deep links pass `camera?panel={panel}&style={style}`; both params may be null.
 */
/** Page transition duration (ms). Kept short so long camera-entry animation does not amplify init-delay perception. */
private const val NAV_ANIM_MS = 300

object Routes {
    const val HOME = "home"
    const val EDITOR = "editor"
    const val VIDEO_EDITOR = "video_editor"
    const val ARG_PANEL = "panel"
    const val ARG_STYLE = "style"
    const val CAMERA = "camera?$ARG_PANEL={$ARG_PANEL}&$ARG_STYLE={$ARG_STYLE}"

    /** Build camera deep-link route: no args = enter camera without opening a panel. */
    fun camera(panel: BeautyConfig.PanelTab? = null, style: BeautyStyleType? = null): String {
        val params = buildList {
            panel?.let { add("$ARG_PANEL=${it.name}") }
            style?.let { add("$ARG_STYLE=${it.name}") }
        }
        return if (params.isEmpty()) "camera" else "camera?" + params.joinToString("&")
    }
}

/** Parse panel arg to [BeautyConfig.PanelTab]; invalid/blank → null. Pure function for JVM tests. */
fun parsePanelArg(name: String?): BeautyConfig.PanelTab? {
    if (name.isNullOrBlank()) return null
    return runCatching { BeautyConfig.PanelTab.valueOf(name) }.getOrNull()
}

/** Parse style arg to [BeautyStyleType] by enum name in styleOptions; blank/invalid → null. Pure function for JVM tests. */
fun parseStyleArg(name: String?): BeautyStyleType? {
    if (name.isNullOrBlank()) return null
    return BeautyConfig.styleOptions.firstOrNull { it.type.name == name }?.type
}

/**
 * Single-Activity navigation host: home start (light) + camera child (dark); theme and status-bar icon contrast per page.
 */
@Composable
fun AppNavigation() {
    val navController = rememberNavController()
    val context = LocalContext.current

    // Editor image/video Uri passed in memory (not in route) to avoid content:// escaping/permission issues (KTD#9)
    var editorUri by remember { mutableStateOf<Uri?>(null) }
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            // Route by mime: video → video editor, image → photo editor.
            // popUpTo(HOME) keeps at most one editor above home: cross-type re-pick (e.g. image while on video editor)
            // does not stack editors; back goes to home instead of a stale editor of the other type.
            val isVideo = context.contentResolver.getType(uri)?.startsWith("video/") == true
            val route = if (isVideo) Routes.VIDEO_EDITOR else Routes.EDITOR
            if (isVideo) videoUri = uri else editorUri = uri
            navController.navigate(route) {
                popUpTo(Routes.HOME)
                launchSingleTop = true
            }
        }
    }
    val launchPicker: () -> Unit = {
        mediaPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        )
    }

    // In-app update: auto-check once after entering home (once per process); show dialog when a new version exists
    LaunchedEffect(Unit) { UpdateManager.autoCheckUpdate(context) }
    val updateState by UpdateManager.state.collectAsState()

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        // Unified transitions: forward = new page slides in from right + fade, old slides left; reverse on back; smooth, no flash-through.
        enterTransition = {
            slideIntoContainer(
                AnimatedContentTransitionScope.SlideDirection.Start,
                animationSpec = tween(NAV_ANIM_MS),
            ) + fadeIn(tween(NAV_ANIM_MS))
        },
        exitTransition = {
            slideOutOfContainer(
                AnimatedContentTransitionScope.SlideDirection.Start,
                animationSpec = tween(NAV_ANIM_MS),
            ) + fadeOut(tween(NAV_ANIM_MS))
        },
        popEnterTransition = {
            slideIntoContainer(
                AnimatedContentTransitionScope.SlideDirection.End,
                animationSpec = tween(NAV_ANIM_MS),
            ) + fadeIn(tween(NAV_ANIM_MS))
        },
        popExitTransition = {
            slideOutOfContainer(
                AnimatedContentTransitionScope.SlideDirection.End,
                animationSpec = tween(NAV_ANIM_MS),
            ) + fadeOut(tween(NAV_ANIM_MS))
        },
    ) {
        composable(Routes.HOME) {
            // Light home: status-bar icons must be dark to stay visible (Theme wrapper alone does not fix edge-to-edge icons, KTD#3)
            StatusBarIcons(light = true)
            LanvizeBeautyDemoTheme(darkTheme = false) {
                HomeScreen(
                    onOpenCamera = {
                        navController.navigate(Routes.camera()) { launchSingleTop = true }
                    },
                    onOpenEditor = launchPicker,
                    onOpenPanel = { tab ->
                        navController.navigate(Routes.camera(panel = tab)) { launchSingleTop = true }
                    },
                    onOpenStyle = { style ->
                        navController.navigate(
                            Routes.camera(panel = BeautyConfig.PanelTab.Style, style = style)
                        ) { launchSingleTop = true }
                    },
                )
            }
        }

        composable(Routes.EDITOR) {
            // Dark photo editor: light status-bar icons
            StatusBarIcons(light = false)
            LanvizeBeautyDemoTheme(darkTheme = true) {
                PhotoEditorScreen(
                    uri = editorUri,
                    onBack = { navController.popBackStack() },
                    onPickAnother = launchPicker,
                )
            }
        }

        composable(Routes.VIDEO_EDITOR) {
            // Dark video editor: light status-bar icons
            StatusBarIcons(light = false)
            LanvizeBeautyDemoTheme(darkTheme = true) {
                VideoEditorScreen(
                    uri = videoUri,
                    onBack = { navController.popBackStack() },
                    onPickAnother = launchPicker,
                )
            }
        }

        composable(
            route = Routes.CAMERA,
            arguments = listOf(
                navArgument(Routes.ARG_PANEL) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(Routes.ARG_STYLE) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) { entry ->
            val panel = parsePanelArg(entry.arguments?.getString(Routes.ARG_PANEL))
            val style = parseStyleArg(entry.arguments?.getString(Routes.ARG_STYLE))
            // Dark camera: light status-bar icons
            StatusBarIcons(light = false)
            LanvizeBeautyDemoTheme(darkTheme = true) {
                BeautyCameraScreen(
                    onBack = { navController.popBackStack() },
                    initialPanel = panel,
                    initialStyle = style,
                )
            }
        }
    }

    // Update dialog above navigation (light theme, matches home brand colors)
    LanvizeBeautyDemoTheme(darkTheme = false) {
        UpdateDialog(
            state = updateState,
            onDownload = { info -> UpdateManager.startDownload(context, info) },
            onSkip = { info -> UpdateManager.skip(context, info) },
            onDismiss = { UpdateManager.dismiss() },
        )
    }
}

/**
 * Set status-bar icon contrast per page. Under edge-to-edge, Theme alone does not change icon color; set explicitly.
 */
@Composable
private fun StatusBarIcons(light: Boolean) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = light
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
