package com.localmind.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Periwinkle accent, used sparingly: the loaded-model ring and the assistant mark. */
val Accent = Color(0xFF7C8CF8)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFEDEDF0),
    onPrimary = Color(0xFF1E1F22),
    secondary = Accent,
    onSecondary = Color(0xFF14162B),
    background = Color(0xFF1E1F22),
    onBackground = Color(0xFFEDEDF0),
    surface = Color(0xFF1E1F22),
    onSurface = Color(0xFFEDEDF0),
    surfaceVariant = Color(0xFF2E3035),
    onSurfaceVariant = Color(0xFFA9ABB3),
    surfaceContainerLowest = Color(0xFF17181B),
    surfaceContainerLow = Color(0xFF191A1D),
    surfaceContainer = Color(0xFF26282C),
    surfaceContainerHigh = Color(0xFF2B2D32),
    surfaceContainerHighest = Color(0xFF33353B),
    outline = Color(0xFF4A4D55),
    outlineVariant = Color(0xFF383A41),
    error = Color(0xFFFF8A80),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1E1F22),
    onPrimary = Color.White,
    secondary = Color(0xFF4F5FD8),
    onSecondary = Color.White,
    background = Color.White,
    onBackground = Color(0xFF1E1F22),
    surface = Color.White,
    onSurface = Color(0xFF1E1F22),
    surfaceVariant = Color(0xFFF1F2F4),
    onSurfaceVariant = Color(0xFF5E616B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8F8FA),
    surfaceContainer = Color(0xFFF3F4F6),
    surfaceContainerHigh = Color(0xFFEEEFF2),
    surfaceContainerHighest = Color(0xFFE7E8EC),
    outline = Color(0xFFC9CBD2),
    outlineVariant = Color(0xFFE3E4E8),
    error = Color(0xFFC62828),
)

private val AppTypography = Typography().run {
    copy(
        bodyLarge = bodyLarge.copy(fontSize = 16.sp, lineHeight = 25.sp),
        bodyMedium = bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

val CodeTextStyle = TextStyle(fontSize = 13.sp, lineHeight = 19.sp)

@Composable
fun LocalMindTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
