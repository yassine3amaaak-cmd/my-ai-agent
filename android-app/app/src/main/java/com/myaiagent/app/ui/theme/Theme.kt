package com.myaiagent.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF9B8CFF),
    secondary = Color(0xFF66D7C6),
    background = Color(0xFF090B12),
    surface = Color(0xFF151827),
    surfaceVariant = Color(0xFF20243A),
    error = Color(0xFFFF6B7A)
)

@Composable
fun MyAiAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, content = content)
}
