package com.siam.perpradartradingstudio.ui.theme

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val StudioDarkColorScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = LightText,
    secondary = CyanAbsorption,
    onSecondary = AppBackground,
    tertiary = GoldNeutral,
    background = AppBackground,
    onBackground = LightText,
    surface = DebugPanelBg,
    onSurface = LightText,
    surfaceVariant = CardBackground,
    onSurfaceVariant = GrayText,
    outline = ElevatedBorder,
    error = CoralNegative,
    onError = LightText
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PerpRadarTradingStudioTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = StudioDarkColorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = Typography,
        content = content
    )
}
