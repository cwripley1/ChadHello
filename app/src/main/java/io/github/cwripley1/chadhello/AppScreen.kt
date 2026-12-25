package io.github.cwripley1.chadhello

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.cwripley1.chadhello.botany.BotanyScreen
import io.github.cwripley1.chadhello.finance.FinanceScreen
import io.github.cwripley1.chadhello.homes.NearestHomeScreen
import io.github.cwripley1.chadhello.signin.SignedIn
import kotlinx.coroutines.launch

private enum class Section(val label: String, val icon: String) { HOMES("Homes", "🏠"), BOTANY("Botany", "🌵"), FINANCE("Finance", "💵") }

/**
 * [name] is null for someone who skipped signing in. [expired] means they need to sign in to the server again,
 * and [hasSession] that they're signed in to it. [needsServer] says why Botany and Finance can't use it, if they can't.
 */
@Composable
fun AppScreen(name: String?, expired: Boolean, hasSession: Boolean, needsServer: String?, onSignedIn: suspend (SignedIn) -> Unit, onSignOut: () -> Unit) {
    val pager = rememberPagerState { Section.entries.size }
    val scope = rememberCoroutineScope()
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                Section.entries.forEachIndexed { index, section ->
                    NavigationBarItem(
                        selected = pager.currentPage == index,
                        onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        // The label already names the section, so screen readers skip the icon.
                        icon = { Text(section.icon, Modifier.clearAndSetSemantics {}) },
                        label = { Text(section.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        // Keeps the other sections loaded, so switching doesn't lose its results.
        HorizontalPager(pager, Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding(), beyondViewportPageCount = Section.entries.size - 1) { page ->
            when (Section.entries[page]) {
                Section.HOMES -> NearestHomeScreen(name, expired, onSignedIn, onSignOut)
                Section.BOTANY -> BotanyScreen(needsServer)
                Section.FINANCE -> FinanceScreen(hasSession)
            }
        }
    }
}
