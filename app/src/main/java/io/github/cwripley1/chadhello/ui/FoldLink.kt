package io.github.cwripley1.chadhello.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/**
 * A one-line link that opens or closes an explanation under it. Compact on purpose: a full button's height and
 * padding left big gaps between these lines.
 */
@Composable
fun FoldLink(label: String, open: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Text(
    label,
    modifier
        .semantics { stateDescription = if (open) "Open" else "Closed" }
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 4.dp, vertical = 6.dp),
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.primary
)
