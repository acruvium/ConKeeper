package com.conkeeper.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 캔버스 원본에서 가져온 브랜드 색. */
val BrandBlue = Color(0xFF0A66D8)
val BrandBlueLight = Color(0xFF4A90E8)
val ScreenBackground = Color(0xFFF2F3F5)
val ScreenBackgroundDark = Color(0xFF101317)
val CardWhite = Color(0xFFFFFFFF)
val CardDark = Color(0xFF1A1F26)
val ExpiringOrange = Color(0xFFE8710A)
val ExpiredRed = Color(0xFFD93025)
val SuccessGreen = Color(0xFF188038)

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E7FB),
    onPrimaryContainer = Color(0xFF0A3A75),
    secondary = Color(0xFF55617A),
    background = ScreenBackground,
    onBackground = Color(0xFF1A1D21),
    surface = CardWhite,
    onSurface = Color(0xFF1A1D21),
    surfaceVariant = Color(0xFFE3E6EB),
    onSurfaceVariant = Color(0xFF5A6270),
    error = ExpiredRed,
)

private val DarkColors = darkColorScheme(
    primary = BrandBlueLight,
    onPrimary = Color(0xFF06264F),
    primaryContainer = Color(0xFF123A6B),
    onPrimaryContainer = Color(0xFFD7E7FB),
    secondary = Color(0xFFA8B3C9),
    background = ScreenBackgroundDark,
    onBackground = Color(0xFFE4E7EC),
    surface = CardDark,
    onSurface = Color(0xFFE4E7EC),
    surfaceVariant = Color(0xFF2A313B),
    onSurfaceVariant = Color(0xFFA8B3C9),
    error = Color(0xFFFF8A80),
)

@Composable
fun ConKeeperTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}