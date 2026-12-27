package com.huskydg.serverless.ui.theme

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

private val SeedPrimary = Color(0xFF3B6939) // fallback (<Android 12): a calm green, VLESS/network vibe
private val LightFallback = lightColorScheme(primary = SeedPrimary)
private val DarkFallback = darkColorScheme(primary = Color(0xFF9FD497))

@Composable
fun ServerlessTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val dynamicColorAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val colorScheme = when {
        dynamicColorAvailable && darkTheme -> dynamicDarkColorScheme(context)
        dynamicColorAvailable && !darkTheme -> dynamicLightColorScheme(context)
        darkTheme -> DarkFallback
        else -> LightFallback
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = MaterialTheme.typography,
        content = content
    )
}
