package io.github.cwripley1.chadhello.update

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

/** Always downloads the newest release, so a link shared today keeps working. */
const val DOWNLOAD_LINK = "https://github.com/cwripley1/ChadHello/releases/latest/download/ChadHello.apk"

/** Copies the app's download link, to paste into a message. */
@Composable
fun ShareAppButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var copies by remember { mutableStateOf(0) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copies) {
        if (copies == 0) return@LaunchedEffect
        copied = true
        delay(4_000)
        copied = false
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton(onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("ChadHello download link", DOWNLOAD_LINK))
            copies++
        }) { Text(if (copied) "Link copied" else "Share with friends") }
        if (copied) Text("Paste it into a message. It works on Android phones only.", style = MaterialTheme.typography.bodySmall)
    }
}
