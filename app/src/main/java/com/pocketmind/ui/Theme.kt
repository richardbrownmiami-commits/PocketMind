package com.pocketmind.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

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
    outline = Color(0xFF8993B0),
    surfaceTint = Color(0xFF465FEA)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB58CFF),
    onPrimary = Color(0xFF170B2B),
    primaryContainer = Color(0xFF39205F),
    onPrimaryContainer = Color(0xFFF0E5FF),
    secondary = Color(0xFF64D8F5),
    tertiary = Color(0xFF8B9BFF),
    background = Color(0xFF090A12),
    surface = Color(0xFF121522),
    surfaceVariant = Color(0xFF202438),
    outline = Color(0xFF555D7D),
    surfaceTint = Color(0xFFB58CFF)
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
