package com.localflow.android.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Exact LocalFlow palette from the product documentation. */
object LfPalette {
    val Background = Color(0xFF0B0E14)
    val Sidebar = Color(0xFF0D1119)
    val Surface = Color(0xFF111722)
    val SurfaceAlt = Color(0xFF171F2E)
    val Hover = Color(0xFF1D2739)
    val Border = Color(0xFF222D40)
    val SoftBorder = Color(0xFF1A2333)
    val Input = Color(0xFF0E131D)
    val MainText = Color(0xFFE8ECF4)
    val MutedText = Color(0xFF8B96A9)
    val FaintText = Color(0xFF647085)
    val PrimaryBlue = Color(0xFF5B8DEF)
    val DeepBlue = Color(0xFF3B6FE0)
    val Cyan = Color(0xFF22D3EE)
    val Purple = Color(0xFFA78BFA)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFF87171)
    val BrandGradientStart = Color(0xFF4F8CFF)
    val BrandGradientEnd = Color(0xFF22D3EE)
    val DarkGlyph = Color(0xFF090D16)
    val Scrim = Color(0x99060A12)
}

val LfBrandBrush: Brush = Brush.linearGradient(
    listOf(LfPalette.BrandGradientStart, LfPalette.BrandGradientEnd),
)

private val LfColorScheme = darkColorScheme(
    primary = LfPalette.PrimaryBlue,
    onPrimary = Color.White,
    primaryContainer = LfPalette.DeepBlue,
    onPrimaryContainer = LfPalette.MainText,
    secondary = LfPalette.Cyan,
    onSecondary = LfPalette.DarkGlyph,
    secondaryContainer = Color(0xFF123A46),
    onSecondaryContainer = LfPalette.Cyan,
    tertiary = LfPalette.Purple,
    onTertiary = LfPalette.DarkGlyph,
    background = LfPalette.Background,
    onBackground = LfPalette.MainText,
    surface = LfPalette.Surface,
    onSurface = LfPalette.MainText,
    surfaceVariant = LfPalette.SurfaceAlt,
    onSurfaceVariant = LfPalette.MutedText,
    surfaceTint = LfPalette.PrimaryBlue,
    inverseSurface = LfPalette.MainText,
    inverseOnSurface = LfPalette.Background,
    error = LfPalette.Danger,
    onError = Color(0xFF1B0808),
    errorContainer = Color(0xFF3A1717),
    onErrorContainer = LfPalette.Danger,
    outline = LfPalette.Border,
    outlineVariant = LfPalette.SoftBorder,
    scrim = LfPalette.Scrim,
    surfaceBright = LfPalette.SurfaceAlt,
    surfaceDim = LfPalette.Background,
    surfaceContainer = LfPalette.Surface,
    surfaceContainerHigh = LfPalette.SurfaceAlt,
    surfaceContainerHighest = LfPalette.Hover,
    surfaceContainerLow = LfPalette.Sidebar,
    surfaceContainerLowest = LfPalette.Background,
)

private val LfTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.4).sp,
        color = LfPalette.MainText,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
        color = LfPalette.MainText,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
        color = LfPalette.MainText,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        color = LfPalette.MainText,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = LfPalette.MainText,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = LfPalette.MainText,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        color = LfPalette.MainText,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = LfPalette.MainText,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = LfPalette.MutedText,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
        color = LfPalette.MainText,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.4.sp,
        color = LfPalette.MutedText,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.5.sp,
        color = LfPalette.MutedText,
    ),
)

private val LfShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

@Composable
fun LocalFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LfColorScheme,
        typography = LfTypography,
        shapes = LfShapes,
        content = content,
    )
}

val LfMonoFamily: FontFamily = FontFamily.Monospace
