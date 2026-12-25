package io.github.cwripley1.chadhello.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/** ChadHello's own colors, type and shapes. It doesn't take colors from the wallpaper, so every phone looks the same. */
@Composable
fun ChadHelloTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) ChadHelloDark else ChadHelloLight,
        typography = Typography,
        shapes = Shapes,
        content = content
    )
}
