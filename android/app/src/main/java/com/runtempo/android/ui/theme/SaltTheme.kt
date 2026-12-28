package com.runtempo.android.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.runtempo.android.model.AccentPreset
import com.runtempo.android.model.AppThemeMode

@Immutable
data class SaltColors(
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val card: Color,
    val cardElevated: Color,
    val floatingBar: Color,
    val border: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val accentSoft: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val isDark: Boolean
)

val LocalSaltColors = staticCompositionLocalOf<SaltColors> {
    error("SaltColors not provided")
}

object SaltTheme {
    val colors: SaltColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSaltColors.current
}

private val SaltTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.8).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.15).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        letterSpacing = 0.25.sp
    )
)

@Composable
fun RunTempoSaltTheme(
    themeMode: AppThemeMode,
    accentPreset: AccentPreset,
    dynamicAccentArgb: Long,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val effectiveDark = when (themeMode) {
        AppThemeMode.DARK, AppThemeMode.OLED_BLACK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> systemDark
    }
    val isOled = themeMode == AppThemeMode.OLED_BLACK

    val rawAccent = if (accentPreset == AccentPreset.ALBUM_DYNAMIC) {
        Color(dynamicAccentArgb).let { candidate ->
            // Keep album-extracted accent readable on both dark & light themes
            if (effectiveDark && candidate.luminance() < 0.16f) {
                Color(
                    red = (candidate.red * 0.65f + 0.35f).coerceIn(0f, 1f),
                    green = (candidate.green * 0.65f + 0.35f).coerceIn(0f, 1f),
                    blue = (candidate.blue * 0.65f + 0.35f).coerceIn(0f, 1f),
                    alpha = 1f
                )
            } else if (!effectiveDark && candidate.luminance() > 0.72f) {
                Color(
                    red = (candidate.red * 0.68f).coerceIn(0f, 1f),
                    green = (candidate.green * 0.68f).coerceIn(0f, 1f),
                    blue = (candidate.blue * 0.68f).coerceIn(0f, 1f),
                    alpha = 1f
                )
            } else {
                candidate.copy(alpha = 1f)
            }
        }
    } else {
        Color(accentPreset.argb)
    }

    val accent by animateColorAsState(
        targetValue = rawAccent,
        animationSpec = tween(durationMillis = 360),
        label = "saltAccent"
    )

    val saltColors = if (effectiveDark) {
        if (isOled) {
            SaltColors(
                background = Color(0xFF000000),
                surface = Color(0xFF07090D),
                surfaceVariant = Color(0xFF141821),
                card = Color(0xFF0D1016),
                cardElevated = Color(0xFF161B25),
                floatingBar = Color(0xF20D1118),
                border = Color(0x22FFFFFF),
                divider = Color(0x12FFFFFF),
                textPrimary = Color(0xFFF3F6FB),
                textSecondary = Color(0xFF9BA5B7),
                textTertiary = Color(0xFF667085),
                accent = accent,
                accentSoft = accent.copy(alpha = 0.16f),
                success = Color(0xFF10B981),
                warning = Color(0xFFF59E0B),
                error = Color(0xFFF43F5E),
                isDark = true
            )
        } else {
            SaltColors(
                background = Color(0xFF0B0E14),
                surface = Color(0xFF101520),
                surfaceVariant = Color(0xFF1C2331),
                card = Color(0xFF151A24),
                cardElevated = Color(0xFF1D2432),
                floatingBar = Color(0xF0151B27),
                border = Color(0x1EFFFFFF),
                divider = Color(0x10FFFFFF),
                textPrimary = Color(0xFFF2F5FA),
                textSecondary = Color(0xFF9CA6B8),
                textTertiary = Color(0xFF6B768B),
                accent = accent,
                accentSoft = accent.copy(alpha = 0.16f),
                success = Color(0xFF10B981),
                warning = Color(0xFFF59E0B),
                error = Color(0xFFF43F5E),
                isDark = true
            )
        }
    } else {
        SaltColors(
            background = Color(0xFFF4F6FA),
            surface = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFE9EDF5),
            card = Color(0xFFFFFFFF),
            cardElevated = Color(0xFFF9FAFD),
            floatingBar = Color(0xF5FFFFFF),
            border = Color(0x180F172A),
            divider = Color(0x0E0F172A),
            textPrimary = Color(0xFF111827),
            textSecondary = Color(0xFF526074),
            textTertiary = Color(0xFF8896AA),
            accent = accent,
            accentSoft = accent.copy(alpha = 0.12f),
            success = Color(0xFF059669),
            warning = Color(0xFFD97706),
            error = Color(0xFFE11D48),
            isDark = false
        )
    }

    val materialScheme = if (effectiveDark) {
        darkColorScheme(
            primary = saltColors.accent,
            onPrimary = Color.White,
            primaryContainer = saltColors.accentSoft,
            onPrimaryContainer = saltColors.textPrimary,
            secondary = saltColors.accent,
            onSecondary = Color.White,
            background = saltColors.background,
            onBackground = saltColors.textPrimary,
            surface = saltColors.card,
            onSurface = saltColors.textPrimary,
            surfaceVariant = saltColors.surfaceVariant,
            onSurfaceVariant = saltColors.textSecondary,
            outline = saltColors.border,
            outlineVariant = saltColors.divider,
            error = saltColors.error,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = saltColors.accent,
            onPrimary = Color.White,
            primaryContainer = saltColors.accentSoft,
            onPrimaryContainer = saltColors.accent,
            secondary = saltColors.accent,
            onSecondary = Color.White,
            background = saltColors.background,
            onBackground = saltColors.textPrimary,
            surface = saltColors.card,
            onSurface = saltColors.textPrimary,
            surfaceVariant = saltColors.surfaceVariant,
            onSurfaceVariant = saltColors.textSecondary,
            outline = saltColors.border,
            outlineVariant = saltColors.divider,
            error = saltColors.error,
            onError = Color.White
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity() ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(activity.window, view)
            controller.isAppearanceLightStatusBars = !effectiveDark
            controller.isAppearanceLightNavigationBars = !effectiveDark
        }
    }

    CompositionLocalProvider(LocalSaltColors provides saltColors) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = SaltTypography,
            content = content
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
