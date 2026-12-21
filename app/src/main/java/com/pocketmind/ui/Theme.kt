package com.pocketmind.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

private val LightColors = lightColorScheme(
    primary = Color(0xFF465FEA),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5E9FF),
    onPrimaryContainer = Color(0xFF17245F),
    secondary = Color(0xFF596B91),
    tertiary = Color(0xFF8060B8),
    background = Color(0xFFF3F5FC),
    surface = Color(0xFFF9FAFF),
    surfaceVariant = Color(0xFFE7EAF5),
    outline = Color(0xFF8993B0),\n    surfaceTint = Color(0xFF465FEA)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB9C5FF),
    onPrimary = Color(0xFF172D70),
    primaryContainer = Color(0xFF303D83),
    onPrimaryContainer = Color(0xFFE0E6FF),
    secondary = Color(0xFFC0C9E8),
    tertiary = Color(0xFFD4C2FF),
    background = Color(0xFF10131D),
    surface = Color(0xFF171B29),
    surfaceVariant = Color(0xFF252B3D),
    outline = Color(0xFF8995B5),\n    surfaceTint = Color(0xFFB9C5FF)
)

private val PocketMindShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun PocketMindTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = Typography(),
        shapes = PocketMindShapes,
        content = content
    )
}
