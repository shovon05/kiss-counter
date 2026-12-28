package com.android.kissi.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

// Soft, warm blush-rose fallback palette for API 24–30 (API 31+ uses wallpaper dynamic colors)
private val CozyRoseLightColorScheme = lightColorScheme(
    primary = Color(0xFFC4456E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDEE6),
    onPrimaryContainer = Color(0xFF440A20),
    secondary = Color(0xFF835B66),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFCE2E8),
    onSecondaryContainer = Color(0xFF341A23),
    tertiary = Color(0xFF9C6639),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE5CC),
    onTertiaryContainer = Color(0xFF351B05),
    background = Color(0xFFFFF7F5),
    onBackground = Color(0xFF281C20),
    surface = Color(0xFFFFF7F5),
    onSurface = Color(0xFF281C20),
    surfaceVariant = Color(0xFFF5E2E5),
    onSurfaceVariant = Color(0xFF5E4A50),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF1EE),
    surfaceContainer = Color(0xFFFCEBE9),
    surfaceContainerHigh = Color(0xFFF6E3E2),
    surfaceContainerHighest = Color(0xFFF0DCDB),
    outline = Color(0xFF8E7A80),
    outlineVariant = Color(0xFFE0CDD0),
    error = Color(0xFFBE3838),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private val CozyRoseDarkColorScheme = darkColorScheme(
    primary = Color(0xFFFF88A8),
    onPrimary = Color(0xFF4B0F26),
    primaryContainer = Color(0xFF6B233D),
    onPrimaryContainer = Color(0xFFFFDCE6),
    secondary = Color(0xFFE3BAC6),
    onSecondary = Color(0xFF432931),
    secondaryContainer = Color(0xFF53363F),
    onSecondaryContainer = Color(0xFFFFDCE6),
    tertiary = Color(0xFFF7CFA2),
    onTertiary = Color(0xFF4A2E12),
    tertiaryContainer = Color(0xFF63401F),
    onTertiaryContainer = Color(0xFFFFE6CB),
    background = Color(0xFF191015),
    onBackground = Color(0xFFFAECEF),
    surface = Color(0xFF191015),
    onSurface = Color(0xFFFAECEF),
    surfaceVariant = Color(0xFF3E2932),
    onSurfaceVariant = Color(0xFFD6B9C3),
    surfaceContainerLowest = Color(0xFF120B0F),
    surfaceContainerLow = Color(0xFF21151B),
    surfaceContainer = Color(0xFF281A21),
    surfaceContainerHigh = Color(0xFF322129),
    surfaceContainerHighest = Color(0xFF3C2832),
    outline = Color(0xFF9F848F),
    outlineVariant = Color(0xFF49323C),
    error = Color(0xFFF69999),
    onError = Color(0xFF4E0E10),
    errorContainer = Color(0xFF7B2123),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val CozyShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(30.dp),
    extraLarge = RoundedCornerShape(38.dp)
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun KissCounterTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> CozyRoseDarkColorScheme
        else -> CozyRoseLightColorScheme
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = CozyShapes,
        content = content
    )
}
