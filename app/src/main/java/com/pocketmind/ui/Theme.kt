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
    primary = Color(0xFF365DCC),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE1E8FF),
    onPrimaryContainer = Color(0xFF10265F),
    secondary = Color(0xFF52617D),
    tertiary = Color(0xFF65558F),
    background = Color(0xFFF5F7FC),
    surface = Color(0xFFFBFCFF),
    surfaceVariant = Color(0xFFE9EDF6),
    outline = Color(0xFF77839B)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB5C4FF),
    onPrimary = Color(0xFF172D70),
    primaryContainer = Color(0xFF293F80),
    onPrimaryContainer = Color(0xFFE0E6FF),
    secondary = Color(0xFFBEC7E2),
    tertiary = Color(0xFFD0C2FF),
    background = Color(0xFF10131A),
    surface = Color(0xFF171B24),
    surfaceVariant = Color(0xFF252B37),
    outline = Color(0xFF8792A8)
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
