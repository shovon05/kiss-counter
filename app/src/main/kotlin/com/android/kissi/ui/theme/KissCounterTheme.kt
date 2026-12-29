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

// Soft, calming petal-linen & dusk-velvet fallback palette (API 24–30).
// API 31+ honors the phone's wallpaper dynamic colors automatically.
private val CozyRoseLightColorScheme = lightColorScheme(
    primary = Color(0xFFB54E6B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFBE1E7),
    onPrimaryContainer = Color(0xFF431323),
    secondary = Color(0xFF7F636B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF4E4E8),
    onSecondaryContainer = Color(0xFF332026),
    tertiary = Color(0xFFA66F45),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFAE8D8),
    onTertiaryContainer = Color(0xFF3A200D),
    background = Color(0xFFFCF6F4),
    onBackground = Color(0xFF2C2024),
    surface = Color(0xFFFCF6F4),
    onSurface = Color(0xFF2C2024),
    surfaceVariant = Color(0xFFF2E4E6),
    onSurfaceVariant = Color(0xFF635056),
    surfaceContainerLowest = Color(0xFFFFFCFB),
    surfaceContainerLow = Color(0xFFF9EFEC),
    surfaceContainer = Color(0xFFF5EAE7),
    surfaceContainerHigh = Color(0xFFEFE2DF),
    surfaceContainerHighest = Color(0xFFE9DBD8),
    outline = Color(0xFF937F84),
    outlineVariant = Color(0xFFE4D3D5),
    error = Color(0xFFAE4646),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DFDC),
    onErrorContainer = Color(0xFF410E0E)
)

private val CozyRoseDarkColorScheme = darkColorScheme(
    primary = Color(0xFFEE9AB2),
    onPrimary = Color(0xFF481728),
    primaryContainer = Color(0xFF61283B),
    onPrimaryContainer = Color(0xFFFDE0E8),
    secondary = Color(0xFFD8BDC5),
    onSecondary = Color(0xFF3B282E),
    secondaryContainer = Color(0xFF48333A),
    onSecondaryContainer = Color(0xFFF7E2E8),
    tertiary = Color(0xFFEACBA7),
    onTertiary = Color(0xFF442E16),
    tertiaryContainer = Color(0xFF5A3F23),
    onTertiaryContainer = Color(0xFFFBE9D3),
    background = Color(0xFF181215),
    onBackground = Color(0xFFF5ECEF),
    surface = Color(0xFF181215),
    onSurface = Color(0xFFF5ECEF),
    surfaceVariant = Color(0xFF34272D),
    onSurfaceVariant = Color(0xFFCCB6BE),
    surfaceContainerLowest = Color(0xFF120D10),
    surfaceContainerLow = Color(0xFF1E171B),
    surfaceContainer = Color(0xFF231A1F),
    surfaceContainerHigh = Color(0xFF2C2127),
    surfaceContainerHighest = Color(0xFF35282F),
    outline = Color(0xFF98828B),
    outlineVariant = Color(0xFF43323A),
    error = Color(0xFFEB9B9B),
    onError = Color(0xFF4B1214),
    errorContainer = Color(0xFF6D2628),
    onErrorContainer = Color(0xFFF9DFDC)
)

private val CozyShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(18.dp),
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
