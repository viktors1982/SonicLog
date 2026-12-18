package com.soniclog.acoustics

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclog.acoustics.data.model.AppThemeMode
import com.soniclog.acoustics.ui.navigation.SonicLogRoot
import com.soniclog.acoustics.ui.theme.SonicLogTheme
import com.soniclog.acoustics.util.AppLocaleManager

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        val container = (application as SonicLogApp).container

        setContent {
            val loadedSettings by container.settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = null)
            val systemDark = isSystemInDarkTheme()

            val useDarkBars = when (loadedSettings?.themeMode ?: AppThemeMode.OLED_BLACK) {
                AppThemeMode.OLED_BLACK, AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> systemDark
            }
            DisposableEffect(useDarkBars) {
                val style = if (useDarkBars) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }

            val settings = loadedSettings
            if (settings == null) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black))
            } else {
                SonicLogTheme(themeMode = settings.themeMode) {
                    SonicLogRoot(container = container, settings = settings)
                }
            }
        }
    }
}
