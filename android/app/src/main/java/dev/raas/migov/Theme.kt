package dev.raas.migov

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** Palette: white, black and Facebook blue. */
val BrandBlue = Color(0xFF1877F2)
val InkBlack = Color(0xFF050505)
private val ActionBlue = Color(0xFF166FE5)
private val SkyContainer = Color(0xFFE7F0FF)
private val SurfaceGray = Color(0xFFF0F2F5)
private val BorderGray = Color(0xFFDADDE1)
private val MutedText = Color(0xFF5F6368)
private val DarkPrimary = Color(0xFF4293F5)
private val DarkSurface = Color(0xFF0E0F12)
private val DarkVariant = Color(0xFF1C1C1E)
private val DarkMuted = Color(0xFFB0B3B8)

// Semantic success tokens (kept apart from primary blue so "done" never reads as "in progress").
val SuccessLightContainer = Color(0xFFDDF4E4)
val SuccessLightOn = Color(0xFF0B5A2B)
val SuccessDarkContainer = Color(0xFF143D26)
val SuccessDarkOn = Color(0xFFA9E8C0)

// Semantic warning tokens (amber) so "needs attention" is not confused with blue actions.
val WarningLightContainer = Color(0xFFFFF1CC)
val WarningLightOn = Color(0xFF5C4300)
val WarningDarkContainer = Color(0xFF4A3A08)
val WarningDarkOn = Color(0xFFFFE08A)

private val Light = lightColorScheme(
    primary = ActionBlue,
    onPrimary = Color.White,
    primaryContainer = SkyContainer,
    onPrimaryContainer = Color(0xFF0A2540),
    secondary = InkBlack,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4E6EB),
    onSecondaryContainer = InkBlack,
    tertiary = Color(0xFF0A2540),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDCE7F7),
    onTertiaryContainer = Color(0xFF0A2540),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = SurfaceGray,
    onBackground = InkBlack,
    surface = Color.White,
    onSurface = InkBlack,
    surfaceVariant = Color(0xFFE4E6EB),
    onSurfaceVariant = MutedText,
    outline = Color(0xFFCED0D4),
    outlineVariant = BorderGray,
    inverseSurface = InkBlack,
    inverseOnSurface = Color.White,
    inversePrimary = Color(0xFF7AB0FF),
    scrim = InkBlack
)

private val Dark = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = InkBlack,
    primaryContainer = Color(0xFF123A7A),
    onPrimaryContainer = SkyContainer,
    secondary = Color.White,
    onSecondary = InkBlack,
    secondaryContainer = DarkVariant,
    onSecondaryContainer = Color.White,
    tertiary = Color(0xFF9CC4FF),
    onTertiary = InkBlack,
    tertiaryContainer = Color(0xFF123A7A),
    onTertiaryContainer = SkyContainer,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color.Black,
    onBackground = Color.White,
    surface = DarkSurface,
    onSurface = Color.White,
    surfaceVariant = DarkVariant,
    onSurfaceVariant = DarkMuted,
    outline = Color(0xFF3A3B3C),
    outlineVariant = Color(0xFF2A2B2D),
    inverseSurface = Color.White,
    inverseOnSurface = InkBlack,
    inversePrimary = ActionBlue,
    scrim = Color.Black
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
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
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun MigovTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) Dark else Light
    val view = LocalView.current
    SideEffect {
        if (!view.isInEditMode) {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = scheme.surface.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !dark
        }
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
