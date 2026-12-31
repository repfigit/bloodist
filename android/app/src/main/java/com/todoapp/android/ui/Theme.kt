package com.todoapp.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val TodoRed = Color(0xFFDE4C4A)
val PriorityP1 = Color(0xFFEF4444)
val PriorityP2 = Color(0xFFF59E0B)
val PriorityP3 = Color(0xFF3B82F6)
val PriorityP4 = Color(0xFF64748B)
val OkGreen = Color(0xFF22C55E)
val OverdueRed = Color(0xFFF87171)

private val DarkPalette = darkColorScheme(
    primary = TodoRed,
    onPrimary = Color.White,
    background = Color(0xFF111318),
    onBackground = Color(0xFFF1F4F9),
    surface = Color(0xFF181C26),
    onSurface = Color(0xFFF1F4F9),
    surfaceVariant = Color(0xFF222736),
    onSurfaceVariant = Color(0xFF9AA7BE),
    outline = Color(0xFF2D3548),
)

@Composable
fun TodoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkPalette,
        content = content,
    )
}

fun priorityColor(priority: Int): Color = when (priority) {
    4 -> PriorityP1
    3 -> PriorityP2
    2 -> PriorityP3
    else -> PriorityP4
}

fun projectColor(name: String): Color = when (name) {
    "berry_red" -> Color(0xFFB8255F)
    "red" -> Color(0xFFDB4035)
    "orange" -> Color(0xFFFF9933)
    "yellow" -> Color(0xFFFAD000)
    "olive_green" -> Color(0xFFAFB83B)
    "lime_green" -> Color(0xFF7ECC49)
    "green" -> Color(0xFF299438)
    "mint_green" -> Color(0xFF6ACCBC)
    "teal" -> Color(0xFF158FAD)
    "sky_blue" -> Color(0xFF14AAF5)
    "light_blue" -> Color(0xFF96C3EB)
    "blue" -> Color(0xFF4073FF)
    "grape" -> Color(0xFF884DFF)
    "violet" -> Color(0xFFAF38EB)
    "lavender" -> Color(0xFFEB96EB)
    "magenta" -> Color(0xFFE05194)
    "salmon" -> Color(0xFFFF8D85)
    else -> Color(0xFF808080)
}
