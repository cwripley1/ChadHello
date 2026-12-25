package io.github.cwripley1.chadhello.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** A part of Settings that a tab fills in, because the tab holds what it shows. */
enum class SettingsPart { BANK_CONNECTIONS, PLANT_CONNECTIONS, FINANCE }

/** What the plus sheet can add. */
enum class AddKind { BANK, BROKERAGE, PLANT_KEY }

/**
 * What the tabs share with the screens above them. A tab fills in its [SettingsPart]s, since only the tab holds the
 * data and actions behind them, and says what it does when the plus sheet adds something it handles.
 */
class AppHub {
    val parts = mutableStateMapOf<SettingsPart, @Composable () -> Unit>()
    val adders = mutableStateMapOf<AddKind, () -> Unit>()
    /** A line under the sheet's bank rows, such as how many real links are left. */
    var bankHint by mutableStateOf<String?>(null)
    /** The plus sheet is open. */
    var adding by mutableStateOf(false)
}

val LocalAppHub = staticCompositionLocalOf { AppHub() }

/** Shows [content] in Settings as [part] while the calling screen is on. */
@Composable
fun SettingsContent(part: SettingsPart, content: @Composable () -> Unit) {
    val hub = LocalAppHub.current
    val latest by rememberUpdatedState(content)
    DisposableEffect(hub, part) {
        hub.parts[part] = { latest() }
        onDispose { hub.parts.remove(part) }
    }
}

/** Runs [action] when the plus sheet adds [kind], while the calling screen is on. */
@Composable
fun AddHandler(kind: AddKind, action: () -> Unit) {
    val hub = LocalAppHub.current
    val latest by rememberUpdatedState(action)
    DisposableEffect(hub, kind) {
        hub.adders[kind] = { latest() }
        onDispose { hub.adders.remove(kind) }
    }
}
