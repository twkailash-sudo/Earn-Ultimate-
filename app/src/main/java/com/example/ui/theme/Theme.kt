package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class EarnUltimateExtendedColors(
    val isDark: Boolean,
    val background: Color,
    val cardSurface: Color,
    val cardBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val internetConnectedBg: Color,
    val internetConnectedText: Color,
    val internetDisconnectedBg: Color,
    val internetDisconnectedText: Color,
    val vpnNotConnectedBg: Color,
    val vpnNotConnectedText: Color,
    val vpnConnectedBg: Color,
    val vpnConnectedText: Color,
    val actionBlue: Color,
    val actionGreen: Color,
    val accentCyan: Color,
    val feedbackErrorBg: Color,
    val feedbackSuccessBg: Color,
    val headerGradient: List<Color>
)

private val DarkExtendedColors = EarnUltimateExtendedColors(
    isDark = true,
    background = DarkBackground,
    cardSurface = DarkCardSurface,
    cardBorder = DarkCardBorder,
    textPrimary = DarkTextPrimary,
    textSecondary = DarkTextSecondary,
    internetConnectedBg = DarkInternetOkBg,
    internetConnectedText = DarkInternetOkText,
    internetDisconnectedBg = DarkInternetErrBg,
    internetDisconnectedText = DarkInternetErrText,
    vpnNotConnectedBg = DarkVpnIdleBg,
    vpnNotConnectedText = DarkVpnIdleText,
    vpnConnectedBg = DarkVpnActiveBg,
    vpnConnectedText = DarkVpnActiveText,
    actionBlue = BrandBlue,
    actionGreen = BrandGreen,
    accentCyan = BrandCyan,
    feedbackErrorBg = DarkFeedbackErrorBg,
    feedbackSuccessBg = DarkFeedbackSuccessBg,
    headerGradient = listOf(HeaderBlueStart, HeaderCyanMid, HeaderGreenEnd)
)

private val LightExtendedColors = EarnUltimateExtendedColors(
    isDark = false,
    background = LightBackground,
    cardSurface = LightCardSurface,
    cardBorder = LightCardBorder,
    textPrimary = LightTextPrimary,
    textSecondary = LightTextSecondary,
    internetConnectedBg = LightInternetOkBg,
    internetConnectedText = LightInternetOkText,
    internetDisconnectedBg = LightInternetErrBg,
    internetDisconnectedText = LightInternetErrText,
    vpnNotConnectedBg = LightVpnIdleBg,
    vpnNotConnectedText = LightVpnIdleText,
    vpnConnectedBg = LightVpnActiveBg,
    vpnConnectedText = LightVpnActiveText,
    actionBlue = BrandBlue,
    actionGreen = BrandGreen,
    accentCyan = BrandCyan,
    feedbackErrorBg = LightFeedbackErrorBg,
    feedbackSuccessBg = LightFeedbackSuccessBg,
    headerGradient = listOf(HeaderBlueStart, HeaderCyanMid, HeaderGreenEnd)
)

val LocalEarnUltimateColors = staticCompositionLocalOf { DarkExtendedColors }

private val DarkMaterialColorScheme = darkColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    secondary = BrandGreen,
    onSecondary = Color.White,
    tertiary = BrandCyan,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkCardSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkVpnIdleBg,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkCardBorder,
    error = DarkInternetErrText
)

private val LightMaterialColorScheme = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    secondary = BrandGreen,
    onSecondary = Color.White,
    tertiary = BrandCyan,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightCardSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightVpnIdleBg,
    onSurfaceVariant = LightTextSecondary,
    outline = LightCardBorder,
    error = LightInternetErrText
)

val EarnUltimateShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

object EarnUltimateTheme {
    val colors: EarnUltimateExtendedColors
        @Composable get() = LocalEarnUltimateColors.current
}

@Composable
fun EarnUltimateTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors
    val colorScheme = if (darkTheme) DarkMaterialColorScheme else LightMaterialColorScheme

    CompositionLocalProvider(LocalEarnUltimateColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = EarnUltimateTypography,
            shapes = EarnUltimateShapes,
            content = content
        )
    }
}
