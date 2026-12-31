package com.sahalarbani.sahalstudio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BiruIos = Color(0xFF007AFF)

@Composable
fun WorkerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = BiruIos, onPrimary = Color.White,
            background = Color(0xFFF2F2F7), surface = Color.White,
            onBackground = Color(0xFF111111), onSurface = Color(0xFF111111)
        ),
        content = content
    )
}
