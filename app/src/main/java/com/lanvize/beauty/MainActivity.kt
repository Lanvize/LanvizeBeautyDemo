package com.lanvize.beauty

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.lanvize.beauty.ui.nav.AppNavigation

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        // Manual language selection overrides the system locale; no selection = follow system.
        super.attachBaseContext(AppLanguage.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Android 12+ splash: icon is transparent in values-v31 theme;
        // installSplashScreen dismisses after first frame so home appears immediately.
        installSplashScreen()
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        setContent {
            // Theme applied per destination (light home / dark camera)
            AppNavigation()
        }
    }
}
