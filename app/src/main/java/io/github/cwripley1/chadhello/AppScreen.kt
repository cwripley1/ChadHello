package io.github.cwripley1.chadhello

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.cwripley1.chadhello.botany.BotanyScreen
import io.github.cwripley1.chadhello.finance.FinanceScreen
import io.github.cwripley1.chadhello.homes.NearestHomeScreen
import io.github.cwripley1.chadhello.settings.AddKind
import io.github.cwripley1.chadhello.settings.AddSheet
import io.github.cwripley1.chadhello.settings.AppHub
import io.github.cwripley1.chadhello.settings.LocalAppHub
import io.github.cwripley1.chadhello.settings.SettingsScreen
import io.github.cwripley1.chadhello.signin.SignedIn
import io.github.cwripley1.chadhello.update.rememberAppUpdate
import kotlinx.coroutines.launch

private enum class Section(val label: String, @DrawableRes val icon: Int) {
    HOMES("Homes", R.drawable.ic_home), BOTANY("Botany", R.drawable.ic_plant), FINANCE("Finance", R.drawable.ic_wallet)
}

/**
 * [name] is null for someone who skipped signing in. [expired] means they need to sign in to the server again.
 * [needsServer] says why Botany and Finance can't use the server, or is null when they can.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(name: String?, expired: Boolean, needsServer: String?, onSignedIn: suspend (SignedIn) -> Unit, onSignOut: () -> Unit) {
    val pager = rememberPagerState { Section.entries.size }
    val scope = rememberCoroutineScope()
    val update = rememberAppUpdate()
    var settings by rememberSaveable { mutableStateOf(false) }
    val hub = remember { AppHub() }
    BackHandler(enabled = settings) { settings = false }

    /** Opens the tab that handles [kind] and lets it add one. */
    fun add(kind: AddKind) {
        hub.adding = false
        settings = false
        val section = if (kind == AddKind.PLANT_KEY) Section.BOTANY else Section.FINANCE
        scope.launch { pager.animateScrollToPage(section.ordinal) }
        hub.adders[kind]?.invoke()
    }

    CompositionLocalProvider(LocalAppHub provides hub) { Box(Modifier.fillMaxSize()) {
        // Settings opens on top, so the tabs underneath keep what they loaded. Screen readers skip them meanwhile.
        Scaffold(
            modifier = Modifier.fillMaxSize().then(if (settings) Modifier.clearAndSetSemantics {} else Modifier),
            topBar = {
                TopAppBar(
                    title = { Text(Section.entries[pager.currentPage].label) },
                    actions = {
                        IconButton(onClick = { settings = true }) {
                            BadgedBox(badge = { if (update != null) Badge() }) {
                                Icon(
                                    painterResource(R.drawable.ic_settings),
                                    contentDescription = if (update != null) "Settings, update ready" else "Settings"
                                )
                            }
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    Section.entries.forEachIndexed { index, section ->
                        NavigationBarItem(
                            selected = pager.currentPage == index,
                            onClick = { scope.launch { pager.animateScrollToPage(index) } },
                            // The label already names the section, so screen readers skip the icon.
                            icon = { Icon(painterResource(section.icon), contentDescription = null) },
                            label = { Text(section.label) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            // Keeps the other sections loaded, so switching doesn't lose its results.
            HorizontalPager(pager, Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding(), beyondViewportPageCount = Section.entries.size - 1) { page ->
                when (Section.entries[page]) {
                    Section.HOMES -> NearestHomeScreen(name, expired, onSignedIn)
                    Section.BOTANY -> BotanyScreen(needsServer)
                    Section.FINANCE -> FinanceScreen(needsServer)
                }
            }
        }
        if (settings) {
            SettingsScreen(name, expired, update, onSignedIn, onSignOut = {
                settings = false
                onSignOut()
            }, onBack = { settings = false })
        }
        if (hub.adding) AddSheet(hub.bankHint, onPick = ::add, onDismiss = { hub.adding = false })
    } }
}
