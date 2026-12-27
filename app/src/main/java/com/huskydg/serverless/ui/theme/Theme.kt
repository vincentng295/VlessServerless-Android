package com.huskydg.serverless.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Night-sky blue for the path, green only for "connected" (tertiary). */
private val Dark = darkColorScheme(
    primary = Color(0xFF6FD0EC), onPrimary = Color(0xFF00323F),
    primaryContainer = Color(0xFF14445A), onPrimaryContainer = Color(0xFFC3EEFB),
    secondaryContainer = Color(0xFF233552), onSecondaryContainer = Color(0xFFD6E3FF),
    tertiary = Color(0xFF52E0A4), tertiaryContainer = Color(0xFF0F4A35), onTertiaryContainer = Color(0xFFB9F6DA),
    background = Color(0xFF0C1424), onBackground = Color(0xFFE6ECF6),
    surface = Color(0xFF0C1424), onSurface = Color(0xFFE6ECF6),
    surfaceVariant = Color(0xFF172238), onSurfaceVariant = Color(0xFFA8B5CC),
    surfaceContainerHighest = Color(0xFF1D2A43), outline = Color(0xFF5A6A88)
)
private val Light = lightColorScheme(
    primary = Color(0xFF0A6C8E), onPrimary = Color.White,
    primaryContainer = Color(0xFFCBEDF8), onPrimaryContainer = Color(0xFF00323F),
    secondaryContainer = Color(0xFFDDE6F7), onSecondaryContainer = Color(0xFF15233F),
    tertiary = Color(0xFF087A50), tertiaryContainer = Color(0xFFC4F2DC), onTertiaryContainer = Color(0xFF00301E),
    background = Color(0xFFF4F7FB), onBackground = Color(0xFF131C2E),
    surface = Color(0xFFF4F7FB), onSurface = Color(0xFF131C2E),
    surfaceVariant = Color(0xFFFFFFFF), onSurfaceVariant = Color(0xFF51607A),
    surfaceContainerHighest = Color(0xFFFFFFFF), outline = Color(0xFF7C8AA3)
)

@Composable
fun ServerlessTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) Dark else Light, content = content)
}
