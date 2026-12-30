package io.github.cwripley1.chadhello.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** What Botany shares with the screens above it, since only the tab holds its keys and the actions behind them. */
class AppHub(
    /** Closes Settings and shows the Botany tab. */
    val openBotany: () -> Unit = {}
) {
    /** Botany's rows under Connections in Settings. */
    var connections by mutableStateOf<(@Composable () -> Unit)?>(null)
}

val LocalAppHub = staticCompositionLocalOf { AppHub() }

/** Shows [content] under Connections in Settings while the calling screen is on. */
@Composable
fun SettingsConnections(content: @Composable () -> Unit) {
    val hub = LocalAppHub.current
    val latest by rememberUpdatedState(content)
    DisposableEffect(hub) {
        hub.connections = { latest() }
        onDispose { hub.connections = null }
    }
}
