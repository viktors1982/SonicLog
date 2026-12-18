package com.soniclog.acoustics.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.soniclog.acoustics.data.model.AppThemeMode

object SonicColors {
    val HotPink = Color(0xFFEC4899)      // Signature SonicLog accent #EC4899
    val PinkBright = Color(0xFFF472B6)
    val PinkGlow = Color(0xFFFBCFE8)
    val PinkDeep = Color(0xFFBE185D)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Sky = Color(0xFF38BDF8)
    val Violet = Color(0xFFA855F7)
    val Slate = Color(0xFF94A3B8)
    val RedAlert = Color(0xFFEF4444)

    val OledCard = Color(0xFF0E070C)
    val OledBorder = Color(0xFF351326)

    fun forSplDb(db: Double): Color = when {
        db >= 90.0 -> RedAlert
        db >= 80.0 -> Amber
        db >= 60.0 -> HotPink
        else -> Emerald
    }

    fun forDosePct(dosePct: Double): Color = when {
        dosePct >= 100.0 -> RedAlert
        dosePct >= 50.0 -> Amber
        else -> Emerald
    }
}

private val OledColorScheme = darkColorScheme(
    primary = SonicColors.HotPink,
    onPrimary = Color(0xFF2D0318),
    primaryContainer = Color(0xFF420A26),
    onPrimaryContainer = Color(0xFFFCE7F3),
    secondary = SonicColors.Sky,
    onSecondary = Color(0xFF002330),
    secondaryContainer = Color(0xFF082E42),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = SonicColors.Emerald,
    onTertiary = Color(0xFF002116),
    background = Color.Black,
    onBackground = Color(0xFFFDF2F8),
    surface = Color.Black,
    onSurface = Color(0xFFFDF2F8),
    surfaceVariant = SonicColors.OledCard,
    onSurfaceVariant = Color(0xFFC2A3B4),
    outline = SonicColors.OledBorder,
    error = SonicColors.RedAlert
)

private val DarkColorScheme = darkColorScheme(
    primary = SonicColors.HotPink,
    onPrimary = Color(0xFF2D0318),
    primaryContainer = Color(0xFF500E2E),
    onPrimaryContainer = Color(0xFFFCE7F3),
    secondary = SonicColors.Sky,
    onSecondary = Color(0xFF002330),
    secondaryContainer = Color(0xFF0D384F),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = SonicColors.Emerald,
    background = Color(0xFF10080D),
    onBackground = Color(0xFFFDF2F8),
    surface = Color(0xFF180D14),
    onSurface = Color(0xFFFDF2F8),
    surfaceVariant = Color(0xFF22121B),
    onSurfaceVariant = Color(0xFFC8ACBC),
    outline = Color(0xFF422134),
    error = SonicColors.RedAlert
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFDB2777),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFCE7F3),
    onPrimaryContainer = Color(0xFF500724),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFF059669),
    background = Color(0xFFFFF8FB),
    onBackground = Color(0xFF1F0E17),
    surface = Color.White,
    onSurface = Color(0xFF1F0E17),
    surfaceVariant = Color(0xFFFBE9F2),
    onSurfaceVariant = Color(0xFF5F4151),
    outline = Color(0xFFE5C4D6),
    error = Color(0xFFDC2626)
)

@Composable
fun SonicLogTheme(
    themeMode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()

    val colors = when (themeMode) {
        AppThemeMode.OLED_BLACK -> OledColorScheme
        AppThemeMode.DARK -> DarkColorScheme
        AppThemeMode.LIGHT -> LightColorScheme
        AppThemeMode.SYSTEM -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (systemDark) DarkColorScheme else LightColorScheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
