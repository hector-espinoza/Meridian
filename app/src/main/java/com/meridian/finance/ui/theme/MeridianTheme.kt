package com.meridian.finance.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian.finance.domain.model.AccentPalette
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.ThemeMode

@Immutable
data class MeridianExtendedColors(
    val positive: Color,
    val negative: Color,
    val cardBorder: Color,
    val subtleSurface: Color,
    val chartGrid: Color,
    val equityColor: Color,
    val cryptoColor: Color,
    val cashColor: Color,
    val bondColor: Color,
    val realEstateColor: Color,
    val retirement401kColor: Color
) {
    fun colorForClass(assetClass: AssetClass): Color = when (assetClass) {
        AssetClass.STOCK_ETF -> equityColor
        AssetClass.CRYPTO -> cryptoColor
        AssetClass.CASH_HYSA -> cashColor
        AssetClass.BOND_CUSTOM -> bondColor
        AssetClass.REAL_ESTATE -> realEstateColor
        AssetClass.RETIREMENT_401K -> retirement401kColor
    }
}

val LocalMeridianColors = staticCompositionLocalOf {
    MeridianExtendedColors(
        positive = Color(0xFF10B981),
        negative = Color(0xFFF43F5E),
        cardBorder = Color(0xFF1F2937),
        subtleSurface = Color(0xFF141B24),
        chartGrid = Color(0xFF1E2733),
        equityColor = Color(0xFF10B981),
        cryptoColor = Color(0xFF8B5CF6),
        cashColor = Color(0xFF38BDF8),
        bondColor = Color(0xFFF59E0B),
        realEstateColor = Color(0xFFF97316),
        retirement401kColor = Color(0xFF06B6D4)
    )
}

private val MeridianTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 38.sp,
        lineHeight = 44.sp,
        letterSpacing = (-1.0).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp
    )
)

private val MeridianShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MeridianTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    accentPalette: AccentPalette = AccentPalette.OBSIDIAN_EMERALD,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val colorScheme: ColorScheme = if (
        accentPalette == AccentPalette.DYNAMIC_YOU && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        buildColorScheme(isDark = isDark, palette = accentPalette)
    }

    val extended = if (isDark) {
        MeridianExtendedColors(
            positive = if (accentPalette == AccentPalette.MONOCHROME_SLATE) Color(0xFF4ADE80) else Color(0xFF10B981),
            negative = Color(0xFFF43F5E),
            cardBorder = Color(0xFF1C2430),
            subtleSurface = Color(0xFF11161E),
            chartGrid = Color(0xFF1B232E),
            equityColor = colorScheme.primary,
            cryptoColor = Color(0xFF8B5CF6),
            cashColor = Color(0xFF38BDF8),
            bondColor = Color(0xFFF59E0B),
            realEstateColor = Color(0xFFF97316),
            retirement401kColor = Color(0xFF06B6D4)
        )
    } else {
        MeridianExtendedColors(
            positive = Color(0xFF059669),
            negative = Color(0xFFE11D48),
            cardBorder = Color(0xFFE3E8EF),
            subtleSurface = Color(0xFFF1F5F9),
            chartGrid = Color(0xFFE5EAF0),
            equityColor = colorScheme.primary,
            cryptoColor = Color(0xFF7C3AED),
            cashColor = Color(0xFF0284C7),
            bondColor = Color(0xFFD97706),
            realEstateColor = Color(0xFFEA580C),
            retirement401kColor = Color(0xFF0891B2)
        )
    }

    CompositionLocalProvider(LocalMeridianColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MeridianTypography,
            shapes = MeridianShapes,
            content = content
        )
    }
}

private fun buildColorScheme(isDark: Boolean, palette: AccentPalette): ColorScheme {
    val primaryDark: Color
    val onPrimaryDark: Color
    val primaryContainerDark: Color
    val primaryLight: Color
    val primaryContainerLight: Color

    when (palette) {
        AccentPalette.OBSIDIAN_EMERALD, AccentPalette.DYNAMIC_YOU -> {
            primaryDark = Color(0xFF10B981)
            onPrimaryDark = Color(0xFF04261B)
            primaryContainerDark = Color(0xFF0A2E23)
            primaryLight = Color(0xFF059669)
            primaryContainerLight = Color(0xFFD1FAE5)
        }
        AccentPalette.NORDIC_SAPPHIRE -> {
            primaryDark = Color(0xFF3B82F6)
            onPrimaryDark = Color(0xFF051838)
            primaryContainerDark = Color(0xFF10254A)
            primaryLight = Color(0xFF2563EB)
            primaryContainerLight = Color(0xFFDBEAFE)
        }
        AccentPalette.WARM_AMBER -> {
            primaryDark = Color(0xFFF59E0B)
            onPrimaryDark = Color(0xFF2A1802)
            primaryContainerDark = Color(0xFF3A2506)
            primaryLight = Color(0xFFD97706)
            primaryContainerLight = Color(0xFFFEF3C7)
        }
        AccentPalette.MONOCHROME_SLATE -> {
            primaryDark = Color(0xFFE2E8F0)
            onPrimaryDark = Color(0xFF0B0F14)
            primaryContainerDark = Color(0xFF1E293B)
            primaryLight = Color(0xFF0F172A)
            primaryContainerLight = Color(0xFFE2E8F0)
        }
    }

    return if (isDark) {
        darkColorScheme(
            primary = primaryDark,
            onPrimary = onPrimaryDark,
            primaryContainer = primaryContainerDark,
            onPrimaryContainer = primaryDark,
            secondary = Color(0xFF94A3B8),
            onSecondary = Color(0xFF0B0F14),
            background = Color(0xFF080B0F),
            onBackground = Color(0xFFF1F5F9),
            surface = Color(0xFF0E1319),
            onSurface = Color(0xFFF1F5F9),
            surfaceVariant = Color(0xFF151C25),
            onSurfaceVariant = Color(0xFF8B98A9),
            outline = Color(0xFF263140),
            error = Color(0xFFF43F5E)
        )
    } else {
        lightColorScheme(
            primary = primaryLight,
            onPrimary = Color.White,
            primaryContainer = primaryContainerLight,
            onPrimaryContainer = primaryLight,
            secondary = Color(0xFF475569),
            onSecondary = Color.White,
            background = Color(0xFFF7F9FC),
            onBackground = Color(0xFF0F172A),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF0F172A),
            surfaceVariant = Color(0xFFEEF2F6),
            onSurfaceVariant = Color(0xFF64748B),
            outline = Color(0xFFCBD5E1),
            error = Color(0xFFE11D48)
        )
    }
}
