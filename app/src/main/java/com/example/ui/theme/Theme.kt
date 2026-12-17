package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class AppThemeMode(val label: String) {
    OBSIDIAN_NEON("Obsidienne Néon"),
    EMERALD_DEEP("Émeraude Profond"),
    LIGHT_MINT("Menthe Claire")
}

@Immutable
data class YaFatouGlowTokens(
    val neonAccent: Color,
    val neonGlowSoft: Color,
    val cardBorder: Color,
    val codeBackground: Color,
    val isDark: Boolean
)

val LocalYaFatouGlow = staticCompositionLocalOf {
    YaFatouGlowTokens(
        neonAccent = NeonEmerald,
        neonGlowSoft = EmeraldPrimary.copy(alpha = 0.24f),
        cardBorder = BorderEmerald,
        codeBackground = Color(0xFF070D0A),
        isDark = true
    )
}

private val ObsidianNeonColorScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = OnEmeraldDark,
    primaryContainer = EmeraldDarkContainer,
    onPrimaryContainer = MintWhite,
    secondary = NeonEmerald,
    onSecondary = OnEmeraldDark,
    secondaryContainer = SurfaceVariantDark,
    onSecondaryContainer = MintSecondary,
    tertiary = CyanPulse,
    onTertiary = OnEmeraldDark,
    background = ObsidianBlack,
    onBackground = MintWhite,
    surface = DeepCarbon,
    onSurface = MintWhite,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = MutedSage,
    surfaceContainerLowest = ObsidianBlack,
    surfaceContainerLow = DeepCarbon,
    surfaceContainer = SurfaceElevated,
    surfaceContainerHigh = SurfaceCard,
    surfaceContainerHighest = SurfaceVariantDark,
    outline = BorderEmerald,
    outlineVariant = Color(0xFF152820),
    error = ErrorCoral,
    onError = Color(0xFF2D040C),
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFFD9DF)
)

private val EmeraldDeepColorScheme = darkColorScheme(
    primary = NeonEmerald,
    onPrimary = OnEmeraldDark,
    primaryContainer = EmeraldDeep,
    onPrimaryContainer = MintWhite,
    secondary = EmeraldSoft,
    onSecondary = OnEmeraldDark,
    secondaryContainer = ForestCard,
    onSecondaryContainer = MintSecondary,
    tertiary = CyanPulse,
    onTertiary = OnEmeraldDark,
    background = ForestObsidian,
    onBackground = MintWhite,
    surface = ForestSurface,
    onSurface = MintWhite,
    surfaceVariant = ForestCard,
    onSurfaceVariant = MintSecondary,
    surfaceContainerLowest = ForestObsidian,
    surfaceContainerLow = ForestSurface,
    surfaceContainer = ForestCard,
    surfaceContainerHigh = Color(0xFF153829),
    surfaceContainerHighest = Color(0xFF1B4734),
    outline = Color(0xFF21523E),
    outlineVariant = Color(0xFF143528),
    error = ErrorCoral,
    onError = Color(0xFF2D040C),
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFFD9DF)
)

private val LightMintColorScheme = lightColorScheme(
    primary = EmeraldDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1FAE5),
    onPrimaryContainer = LightMintText,
    secondary = EmeraldPrimary,
    onSecondary = Color.White,
    secondaryContainer = LightMintCard,
    onSecondaryContainer = LightMintText,
    tertiary = Color(0xFF0284C7),
    onTertiary = Color.White,
    background = LightMintBg,
    onBackground = LightMintText,
    surface = LightMintSurface,
    onSurface = LightMintText,
    surfaceVariant = LightMintCard,
    onSurfaceVariant = LightMintMuted,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6FDF9),
    surfaceContainer = LightMintCard,
    surfaceContainerHigh = Color(0xFFD9F3E7),
    surfaceContainerHighest = Color(0xFFC9EBDC),
    outline = LightMintBorder,
    outlineVariant = Color(0xFFDDF3E8),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

val YaFatouShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun YaFatouAiTheme(
    themeMode: AppThemeMode = AppThemeMode.OBSIDIAN_NEON,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        AppThemeMode.OBSIDIAN_NEON -> ObsidianNeonColorScheme
        AppThemeMode.EMERALD_DEEP -> EmeraldDeepColorScheme
        AppThemeMode.LIGHT_MINT -> LightMintColorScheme
    }

    val glowTokens = when (themeMode) {
        AppThemeMode.OBSIDIAN_NEON -> YaFatouGlowTokens(
            neonAccent = NeonEmerald,
            neonGlowSoft = NeonEmerald.copy(alpha = 0.22f),
            cardBorder = BorderEmerald,
            codeBackground = Color(0xFF060C09),
            isDark = true
        )
        AppThemeMode.EMERALD_DEEP -> YaFatouGlowTokens(
            neonAccent = NeonEmerald,
            neonGlowSoft = EmeraldSoft.copy(alpha = 0.26f),
            cardBorder = Color(0xFF21523E),
            codeBackground = Color(0xFF04140D),
            isDark = true
        )
        AppThemeMode.LIGHT_MINT -> YaFatouGlowTokens(
            neonAccent = EmeraldPrimary,
            neonGlowSoft = EmeraldPrimary.copy(alpha = 0.14f),
            cardBorder = LightMintBorder,
            codeBackground = Color(0xFF0E1F18),
            isDark = false
        )
    }

    CompositionLocalProvider(LocalYaFatouGlow provides glowTokens) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = YaFatouTypography,
            shapes = YaFatouShapes,
            content = content
        )
    }
}
