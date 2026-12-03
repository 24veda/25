package com.grammesh.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Project palette
val Lavender = Color(0xFFD1CCDC)
val CharcoalBlue = Color(0xFF424C55)
val LavenderBlush = Color(0xFFF5EDF0)
val Taupe = Color(0xFF886F68)
val DeepMocha = Color(0xFF3D2C2E)

private val Light = lightColorScheme(
    primary = CharcoalBlue, onPrimary = LavenderBlush,
    primaryContainer = Lavender, onPrimaryContainer = DeepMocha,
    secondary = Taupe, onSecondary = LavenderBlush,
    secondaryContainer = Color(0xFFEADFDC), onSecondaryContainer = DeepMocha,
    tertiary = DeepMocha, onTertiary = LavenderBlush,
    background = LavenderBlush, onBackground = DeepMocha,
    surface = LavenderBlush, onSurface = DeepMocha,
    surfaceVariant = Color(0xFFE7E1EA), onSurfaceVariant = CharcoalBlue,
    outline = Taupe, error = Color(0xFFB3261E)
)

private val Dark = darkColorScheme(
    primary = Lavender, onPrimary = DeepMocha,
    primaryContainer = CharcoalBlue, onPrimaryContainer = LavenderBlush,
    secondary = Color(0xFFD2BDB7), onSecondary = DeepMocha,
    secondaryContainer = Color(0xFF5B4744), onSecondaryContainer = LavenderBlush,
    tertiary = Lavender, onTertiary = DeepMocha,
    background = Color(0xFF2A1E20), onBackground = LavenderBlush,
    surface = DeepMocha, onSurface = LavenderBlush,
    surfaceVariant = Color(0xFF4D3E40), onSurfaceVariant = Lavender,
    outline = Taupe, error = Color(0xFFF2B8B5)
)

@Composable
fun GramMeshTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
