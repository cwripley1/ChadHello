package io.github.cwripley1.chadhello.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.cwripley1.chadhello.R

private data class Choice(val kind: AddKind, val title: String, val detail: String, @DrawableRes val icon: Int)

private val choices = listOf(
    Choice(AddKind.BANK, "Bank or card", "Checking, savings, credit cards", R.drawable.ic_bank),
    Choice(AddKind.BROKERAGE, "Brokerage or retirement", "401k, IRA, brokerage", R.drawable.ic_trending_up),
    Choice(AddKind.PLANT_KEY, "Plant ID key", "Pl@ntNet or Claude, for Botany", R.drawable.ic_plant)
)

/** The plus button's sheet: one place to add anything new. [onPick] gets the choice; [hint] goes under the bank rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(hint: String?, onPick: (AddKind) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text("Add a connection", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            choices.forEach { choice ->
                ListItem(
                    headlineContent = { Text(choice.title) },
                    supportingContent = { Text(choice.detail) },
                    leadingContent = { Icon(painterResource(choice.icon), contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { onPick(choice.kind) }.padding(horizontal = 8.dp)
                )
            }
            hint?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            }
        }
    }
}
