package com.aitoolbox.app.ui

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

private val Light = lightColorScheme(
    primary = Color(0xFF4A4AC9), onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E0FF), onPrimaryContainer = Color(0xFF0B0A6B),
    secondary = Color(0xFF5C5D72), tertiary = Color(0xFF79536A),
    surface = Color(0xFFFCF8FF), background = Color(0xFFFCF8FF),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFC1C1FF), onPrimary = Color(0xFF1D1C9B),
    primaryContainer = Color(0xFF3333B0), onPrimaryContainer = Color(0xFFE2E0FF),
    secondary = Color(0xFFC5C4DD), tertiary = Color(0xFFEBB9D4),
    surface = Color(0xFF131318), background = Color(0xFF131318),
)

@Composable
fun AIToolboxTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
