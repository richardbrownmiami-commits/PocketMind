package com.pocketmind.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight

private val PocketMindColors = darkColorScheme(
    primary = Color(0xFF00F0FF),
    onPrimary = Color(0xFF061322),
    primaryContainer = Color(0xFF203C46),
    onPrimaryContainer = Color(0xFFDDF8FC),
    secondary = Color(0xFF8B5CF6),
    onSecondary = Color(0xFF241B3D),
    secondaryContainer = Color(0xFF342B50),
    onSecondaryContainer = Color(0xFFEAE2FF),
    tertiary = Color(0xFFA8D6B8),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFE8EDF2),
    surface = Color(0xFF111D32),
    onSurface = Color(0xFFE8EDF2),
    surfaceVariant = Color(0xFF202A35),
    onSurfaceVariant = Color(0xFFAAB7C4),
    outline = Color(0xFF3B4855),
    outlineVariant = Color(0xFF2B3742),
    surfaceTint = Color(0xFF00F0FF)
)

private val PocketMindShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

@Composable
fun PocketMindTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PocketMindColors,
        typography = Typography(
            headlineLarge = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
            headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
            headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
            titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
            bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
            bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
            labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
            labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
        ),
        shapes = PocketMindShapes,
        content = content
    )
}


/**
 * Keeps PocketMind screens usable on compact phones while preventing content
 * from stretching excessively on tablets and wide landscape displays.
 */
@Composable
fun AdaptiveContentFrame(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val contentWidth = maxWidth.coerceAtMost(760.dp)
        Box(
            modifier = Modifier
                .width(contentWidth)
                .fillMaxHeight()
                .align(Alignment.TopCenter)
        ) {
            content()
        }
    }
}
