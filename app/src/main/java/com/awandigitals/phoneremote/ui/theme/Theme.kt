package com.awandigitals.phoneremote.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColorScheme = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9EBFF),
    onPrimaryContainer = Color(0xFF00325F),
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2E8F0),
    onSecondaryContainer = Color(0xFF1E293B),
    tertiary = Color(0xFF0E7490),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCFF3FA),
    onTertiaryContainer = Color(0xFF083344),
    background = Color(0xFFF7F8FB),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFF7F8FB),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEAEEF5),
    onSurfaceVariant = Color(0xFF55617A),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF1F3F8),
    surfaceContainerHigh = Color(0xFFECEFF5),
    surfaceContainerHighest = Color(0xFFE7EBF3),
    outline = Color(0xFF8A94A8),
    outlineVariant = Color(0xFFDFE4EE),
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF8AC4FF),
    onPrimary = Color(0xFF002D57),
    primaryContainer = Color(0xFF004A93),
    onPrimaryContainer = Color(0xFFD9EBFF),
    secondary = Color(0xFFB6C2D6),
    onSecondary = Color(0xFF1E293B),
    secondaryContainer = Color(0xFF334155),
    onSecondaryContainer = Color(0xFFE2E8F0),
    tertiary = Color(0xFF67E8F9),
    onTertiary = Color(0xFF083344),
    tertiaryContainer = Color(0xFF155E75),
    onTertiaryContainer = Color(0xFFCFF3FA),
    background = Color(0xFF0B0F19),
    onBackground = Color(0xFFE6EAF2),
    surface = Color(0xFF0B0F19),
    onSurface = Color(0xFFE6EAF2),
    surfaceVariant = Color(0xFF232A3B),
    onSurfaceVariant = Color(0xFF9CA7BC),
    surfaceContainerLowest = Color(0xFF070A12),
    surfaceContainerLow = Color(0xFF121724),
    surfaceContainer = Color(0xFF161C2A),
    surfaceContainerHigh = Color(0xFF1C2333),
    surfaceContainerHighest = Color(0xFF232B3D),
    outline = Color(0xFF6B7690),
    outlineVariant = Color(0xFF262E41),
)

@Composable
fun PhoneRemoteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Mati secara default agar warna merek konsisten di semua HP.
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
