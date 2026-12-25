package io.github.cwripley1.chadhello.finance

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.material3.TabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.IconButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ListItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.plaid.link.OpenPlaidLink
import com.plaid.link.Plaid
import com.plaid.link.configuration.linkTokenConfiguration
import com.plaid.link.result.LinkExit
import com.plaid.link.result.LinkSuccess
import io.github.cwripley1.chadhello.R
import io.github.cwripley1.chadhello.settings.AddHandler
import io.github.cwripley1.chadhello.settings.AddKind
import io.github.cwripley1.chadhello.settings.LocalAppHub
import io.github.cwripley1.chadhello.settings.SettingsContent
import io.github.cwripley1.chadhello.settings.SettingsPart
import io.github.cwripley1.chadhello.settings.rowColors
import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.signin.AccountStore
import io.github.cwripley1.chadhello.signin.LocalServerAddress
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MISSING_BANK_PAGE = "https://dashboard.plaid.com/activity/status/oauth-institutions"
private const val MAX_BACKUP_BYTES = 1_000_000

private sealed interface Dialog {
    data class ConfirmLink(val kind: LinkKind) : Dialog
    data class ConfirmRemove(val bank: ShownBank) : Dialog
    data class ConfirmMove(val environment: PlaidEnvironment) : Dialog
    data class ConfirmDeleteCopy(val environment: PlaidEnvironment) : Dialog
    data object ConfirmStartOver : Dialog
    data class OldPassword(val file: Uri) : Dialog
}

/** A bank on the screen. The server holds its token. */
private data class ShownBank(val id: String, val name: String, val environment: PlaidEnvironment)

/**
 * Finance reaches Plaid only through ChadHello's server, which keeps the user's Plaid keys and bank tokens.
 * [needsServer] says why the server can't be used right now, or is null when it can.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceScreen(needsServer: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { FinanceStore(context) }
    val account = remember { AccountStore(context) }
    val address = LocalServerAddress.current
    val server = remember { ServerFinanceRepository(context.packageName, account::sessionToken, store::update, address = address) }
    val realServer = remember {
        ServerFinanceRepository(context.packageName, account::sessionToken, store::update, address = address, environment = PlaidEnvironment.PRODUCTION)
    }
    val hasSession = needsServer == null
    var state by remember { mutableStateOf<FinanceState?>(null) }
    var serverBanks by remember { mutableStateOf<Map<PlaidEnvironment, List<ServerBank>>>(emptyMap()) }
    var unreadable by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<Map<String, BankData>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    // Survives Android closing the app while the user is at their bank.
    var signingIn by rememberSaveable { mutableStateOf<String?>(null) }
    // The Plaid setup steps, opened from the plus sheet while keys are missing.
    var setupOpen by rememberSaveable { mutableStateOf(false) }
    // The account whose own screen is open, by its id.
    var shownAccount by rememberSaveable { mutableStateOf<String?>(null) }
    val hub = LocalAppHub.current
    val uriHandler = LocalUriHandler.current

    // Compose can keep an old copy of a button's action, so the functions below read these when they run, not when they're drawn.
    val signedIn by rememberUpdatedState(hasSession)
    fun serverFor(environment: PlaidEnvironment) = if (environment == PlaidEnvironment.SANDBOX) server else realServer
    val banks = state?.let { saved -> serverBanks[saved.environment].orEmpty().map { ShownBank(it.id, it.name, saved.environment) } }.orEmpty()
    val open = FinanceLock.unlocked || state?.let { it.serverKeys.isEmpty() && it.banks.isEmpty() && it.moved.isEmpty() } != false

    /** Runs one action at a time and shows what went wrong, if anything. [always] is for work that can't be dropped. */
    fun run(always: Boolean = false, action: suspend () -> Unit) {
        if (busy && !always) return
        problem = null
        notice = null
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: UnreadableStateException) {
                unreadable = true
            } catch (e: Exception) {
                problem = userMessage(e)
            } finally {
                busy = false
            }
        }
    }

    suspend fun refresh() {
        if (!signedIn) return
        refreshing = true
        try {
            /** The banks that are already linked can still load if this fails. */
            suspend fun attempt(action: suspend () -> Unit) = try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = userMessage(e)
            }
            // Hands over unconfirmed links of both kinds, because the server reads the kind from each link.
            attempt { server.finishPending() }
            attempt {
                val keys = server.savedKeys()
                state = store.update { it.copy(serverKeys = keys) }
            }
            var saved = store.load()
            state = saved
            val environment = saved.environment
            if (environment !in saved.serverKeys) return
            val holder = serverFor(environment)
            attempt {
                val list = holder.banks()
                serverBanks = serverBanks + (environment to list.banks)
                if (list.unfinished.isNotEmpty()) problem = "Still linking ${list.unfinished.joinToString()}. Pull down to try again."
                if (list.expired.isNotEmpty()) problem = "Linking ${list.expired.joinToString()} took too long to finish. You'll need to link it again."
            }
            // The server counts the real links it makes, so show whichever count is higher.
            if (environment == PlaidEnvironment.PRODUCTION) attempt {
                val used = realServer.realLinksUsed()
                if (used > saved.productionLinks) saved = store.update { it.copy(productionLinks = maxOf(it.productionLinks, used)) }.also { state = it }
            }
            data = serverBanks[environment].orEmpty().map { bank -> scope.async { bank.id to holder.load(bank.id) } }.awaitAll().toMap()
        } finally {
            refreshing = false
        }
    }

    LaunchedEffect(Unit) {
        try {
            state = store.load()
        } catch (_: UnreadableStateException) {
            unreadable = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            problem = "This phone couldn't store Finance data securely."
        }
    }

    // Loads the banks once they're unlocked, and again after switching between fake and real ones.
    LaunchedEffect(state?.environment, FinanceLock.unlocked, state == null, hasSession) {
        val saved = state ?: return@LaunchedEffect
        if (hasSession && (saved.pending.isNotEmpty() || open)) run { refresh() }
    }

    DisposableEffect(context) {
        val lifecycle = (context as ComponentActivity).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            // Turning the phone also stops the screen, but only for a moment.
            if (event == Lifecycle.Event.ON_STOP) FinanceLock.left()
            if (event == Lifecycle.Event.ON_START) FinanceLock.returned()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // These stay registered while Finance is locked, so a result that arrives then isn't lost.
    val linkLauncher = rememberLauncherForActivityResult(OpenPlaidLink()) { result ->
        val bankId = signingIn
        signingIn = null
        when (result) {
            is LinkSuccess -> {
                // The user just signed in to a bank here, so don't ask again right away.
                if (banks.isEmpty()) FinanceLock.unlock()
                // Dropping this would waste a real link.
                run(always = true) {
                    if (bankId == null) serverFor(state?.environment ?: PlaidEnvironment.SANDBOX).finishLink(result.publicToken, result.metadata.institution?.name ?: "Bank")
                    refresh()
                }
            }
            // No error means the user closed it.
            is LinkExit -> result.error?.let { problem = "Plaid: ${it.displayMessage ?: it.errorMessage}" }
        }
    }
    val unlockLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) FinanceLock.unlock()
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) dialog = Dialog.OldPassword(file)
    }

    fun openPlaid(token: suspend () -> String) = run {
        val linkToken = token()
        val session = Plaid.createPlaidLinkSession(context, linkTokenConfiguration { this.token = linkToken })
        linkLauncher.launch(session)
    }

    fun link(kind: LinkKind) {
        signingIn = null
        val holder = serverFor(state?.environment ?: PlaidEnvironment.SANDBOX)
        openPlaid { holder.startLink(kind) }
    }

    fun mover(environment: PlaidEnvironment) = BankMove(serverFor(environment), store::update)

    /** Sends the old keys, banks and link count only when the user asks. */
    fun moveToServer(environment: PlaidEnvironment) = run {
        state = mover(environment).move()
        refresh()
        notice = "Your banks are on your server, and each one loaded there. You can delete the phone's copy now."
    }

    fun deletePhoneCopy(environment: PlaidEnvironment) = run {
        state = mover(environment).deletePhoneCopy()
        refresh()
        notice = "The phone's copy is deleted. Your banks are on your server."
    }

    fun askToLink(kind: LinkKind) {
        val saved = state ?: return
        when {
            !hasScreenLock(context) -> problem = "Set a screen lock on this phone first. Finance uses it to protect your accounts."
            saved.environment == PlaidEnvironment.PRODUCTION -> dialog = Dialog.ConfirmLink(kind)
            else -> link(kind)
        }
    }

    /** The server checks the keys with Plaid and keeps them. The phone never saves them. */
    fun saveKeys(clientId: String, secret: String, environment: PlaidEnvironment) = run {
        serverFor(environment).saveKeys(clientId, secret)
        state = store.update {
            it.copy(serverKeys = it.serverKeys + environment, environment = if (environment == PlaidEnvironment.PRODUCTION) environment else it.environment)
        }
        refresh()
    }

    fun unlock() {
        val intent = unlockIntent(context)
        if (intent == null) problem = "Set a screen lock on this phone to open Finance." else unlockLauncher.launch(intent)
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { if (open && hasSession) run { refresh() } },
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            notice?.let { Text(it) }
            val saved = state
            // The open account, with its bank and what the bank loaded. Null when none is open, or it's gone.
            val opened = shownAccount?.let { id ->
                banks.firstNotNullOfOrNull { bank -> data[bank.id]?.let { found -> found.accounts.find { it.id == id }?.let { Triple(bank, found, it) } } }
            }
            when {
                unreadable -> UnreadableCard(
                    onRetry = {
                        unreadable = false
                        run { state = store.load() }
                    },
                    onStartOver = { dialog = Dialog.ConfirmStartOver }
                )
                saved == null -> Unit
                needsServer != null -> {
                    Text("All your accounts in one place. The app can't move money.")
                    Text(needsServer, color = MaterialTheme.colorScheme.error)
                    if (PlaidEnvironment.entries.any(saved::hasPhoneCopy)) {
                        Text("This phone still has banks from an older version of the app. Once you're signed in, you can move them to your server.")
                    }
                }
                !open -> {
                    Text("Your accounts are locked.")
                    Button(onClick = ::unlock) { Text("Unlock") }
                }
                setupOpen && setupStep(saved) != SetupStep.DONE -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Set up Plaid", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { setupOpen = false }) { Text("Close") }
                    }
                    Small("All your accounts in one place. The app can't move money.")
                    PlaidSetup(
                        saved, busy,
                        SetupActions(
                            hasAccount = { run { state = store.update { it.copy(hasAccount = true) } } },
                            saveKeys = ::saveKeys,
                            checkPackage = {
                                run {
                                    serverFor(saved.environment).startLink(LinkKind.BANK)
                                    state = store.update { it.copy(packageReady = true) }
                                }
                            },
                            linkSandbox = { askToLink(LinkKind.BANK) },
                            skipSandbox = { run { state = store.update { it.copy(sandboxDone = true) } } }
                        )
                    )
                }
                opened != null -> {
                    val (bank, found, account) = opened
                    AccountScreen(bank.name, account, found, onBack = { shownAccount = null })
                }
                else -> {
                    if (banks.isEmpty()) {
                        Text("All your accounts in one place. The app can't move money.")
                        Button(enabled = !busy, onClick = { hub.adding = true }) { Text("Add a bank") }
                    }
                    if (banks.isNotEmpty()) {
                        NetWorth(banks.mapNotNull { data[it.id] }, banks.size)
                        if (saved.environment == PlaidEnvironment.SANDBOX) {
                            Text("Test mode: all of this is fake", Modifier.fillMaxWidth().padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.primary)
                        }
                        banks.forEach { bank ->
                            key(bank.id) {
                                BankCard(
                                    bank, data[bank.id], busy,
                                    onSignIn = {
                                        openPlaid { serverFor(bank.environment).startSignIn(bank.id).also { signingIn = bank.id } }
                                    },
                                    onOpen = { shownAccount = it }
                                )
                            }
                        }
                    }
                    MoveCard(
                        saved, busy,
                        onMove = { dialog = Dialog.ConfirmMove(saved.environment) },
                        onDelete = { dialog = Dialog.ConfirmDeleteCopy(saved.environment) }
                    )
                    if (setupStep(saved) != SetupStep.ACCOUNT) SettingsContent(SettingsPart.FINANCE) {
                        FinanceOptions(
                            saved, busy,
                            onSwitch = { environment -> run { state = store.update { it.copy(environment = environment) } } },
                            onMissingBank = { uriHandler.openUri(MISSING_BANK_PAGE) },
                            onOpenBackup = { openLauncher.launch(arrayOf("*/*")) },
                            onStartOver = { dialog = Dialog.ConfirmStartOver }
                        )
                    }
                }
            }
        }
        if (state != null && !unreadable && needsServer == null && open && banks.isNotEmpty() && shownAccount == null && !(setupOpen && state?.let(::setupStep) != SetupStep.DONE)) {
            ExtendedFloatingActionButton(
                onClick = { hub.adding = true },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text("Add") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
            )
        }
    }

    // What Settings shows under Connections: Plaid's keys and each bank.
    state?.let { saved ->
        SettingsContent(SettingsPart.BANK_CONNECTIONS) {
            BankConnections(
                saved, banks, data, busy, open = open && hasSession,
                onAdd = { hub.adding = true },
                onUnlock = ::unlock,
                onRemove = { dialog = Dialog.ConfirmRemove(it) }
            )
        }
    }
    LaunchedEffect(state?.environment, state?.productionLinks) {
        val saved = state ?: return@LaunchedEffect
        hub.bankHint = if (saved.environment == PlaidEnvironment.PRODUCTION) "${saved.productionLinks} of $TRIAL_LINKS real bank links used"
        else "Test mode: log in to a fake bank with user_good and pass_good. The code is 1234."
    }
    for (kind in listOf(AddKind.BANK to LinkKind.BANK, AddKind.BROKERAGE to LinkKind.BROKERAGE)) {
        AddHandler(kind.first) {
            val saved = state
            when {
                saved == null -> Unit
                needsServer != null -> problem = needsServer
                !open -> unlock()
                saved.packageReady && saved.hasKeys(saved.environment) && setupStep(saved) != SetupStep.SANDBOX -> askToLink(kind.second)
                else -> setupOpen = true
            }
        }
    }

    when (val shown = dialog) {
        null -> Unit
        is Dialog.ConfirmLink -> {
            val used = state?.productionLinks ?: 0
            ConfirmDialog(
                title = "Use a real bank link?",
                text = "This app has used $used of your $TRIAL_LINKS Trial links. A new bank uses one for good, even if you remove it later." +
                    (if (banks.isEmpty()) "" else " Already linked: ${banks.joinToString { it.name }}. To fix one of those, use its Sign in again button instead.") +
                    (if (used >= TRIAL_LINKS) " Plaid will probably refuse this one." else ""),
                action = "Continue",
                onConfirm = {
                    dialog = null
                    link(shown.kind)
                },
                onDismiss = { dialog = null }
            )
        }
        is Dialog.ConfirmRemove -> ConfirmDialog(
            title = "Remove ${shown.bank.name}?",
            text = "Plaid stops reading this bank." +
                if (shown.bank.environment == PlaidEnvironment.PRODUCTION) " You don't get the link back, so linking it again uses another." else "",
            action = "Remove",
            onConfirm = {
                dialog = null
                run {
                    serverFor(shown.bank.environment).remove(shown.bank.id)
                    data = data - shown.bank.id
                    serverBanks = serverBanks.mapValues { (_, list) -> list.filter { it.id != shown.bank.id } }
                }
            },
            onDismiss = { dialog = null }
        )
        is Dialog.ConfirmMove -> {
            val real = shown.environment == PlaidEnvironment.PRODUCTION
            val names = state?.phoneBanks(shown.environment).orEmpty().joinToString { it.name }
            ConfirmDialog(
                title = if (real) "Move your banks to your server?" else "Move your fake banks to your server?",
                text = movedThings(real, names).replaceFirstChar { it.uppercase() } +
                    " go to your server, where they're encrypted. Nothing is linked again. Each bank is checked there first, " +
                    "and the phone keeps its copy until you delete it.",
                action = "Move",
                onConfirm = {
                    dialog = null
                    moveToServer(shown.environment)
                },
                onDismiss = { dialog = null }
            )
        }
        is Dialog.ConfirmDeleteCopy -> ConfirmDialog(
            title = "Delete the phone's copy?",
            text = "Each bank is checked on your server once more first. Then this phone deletes their tokens and your Plaid secret. " +
                "Your banks stay on your server. Any backup file you saved still holds the tokens, so keep it somewhere safe or delete it.",
            action = "Delete",
            onConfirm = {
                dialog = null
                deletePhoneCopy(shown.environment)
            },
            onDismiss = { dialog = null }
        )
        Dialog.ConfirmStartOver -> ConfirmDialog(
            title = "Erase Finance on this phone?",
            text = "This deletes what Finance keeps on this phone, including any banks from an older version that haven't moved to your server. " +
                "Your keys and banks on your server stay there. Real links you've used stay used.",
            action = "Erase",
            onConfirm = {
                dialog = null
                run {
                    state = store.startOver()
                    data = emptyMap()
                    serverBanks = emptyMap()
                    unreadable = false
                }
            },
            onDismiss = { dialog = null }
        )
        is Dialog.OldPassword -> PasswordDialog(
            title = "Enter the backup's password",
            text = "The banks in the backup go to your server, which checks each one with Plaid. Nothing is linked again.",
            onConfirm = { password ->
                dialog = null
                run {
                    val restored = restoreBackup(context, shown.file, password, ::serverFor)
                    notice = if (restored == 0) "That backup has no banks in it." else "Backup restored to your server."
                    refresh()
                }
            },
            onDismiss = { dialog = null }
        )
    }
}

/** What a move sends, as words: "your Sandbox keys and the tokens for My Bank". */
private fun movedThings(real: Boolean, names: String): String {
    val things = listOfNotNull(
        if (real) "your real Plaid keys" else "your Sandbox keys",
        if (real) "your count of real links" else null,
        if (names.isEmpty()) null else "the tokens for $names"
    )
    return if (things.size == 1) things[0] else things.dropLast(1).joinToString() + " and " + things.last()
}

private fun userMessage(problem: Exception): String = when (problem) {
    is ServiceException, is PlaidException -> problem.message.orEmpty()
    is UnreadableStateException -> "This phone can't read its saved Finance data."
    else -> "Something went wrong. Try again."
}

/** Hands the banks in a backup file to the server. Returns how many there were. */
private suspend fun restoreBackup(context: Context, file: Uri, password: String, serverFor: (PlaidEnvironment) -> ServerFinanceRepository): Int {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) throw ServiceException("Backups need Android 8 or newer.")
    val backup = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(file)?.use { stream ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (buffer.size() <= MAX_BACKUP_BYTES) {
                    val count = stream.read(chunk)
                    if (count < 0) break
                    buffer.write(chunk, 0, count)
                }
                buffer.toByteArray()
            }
        } catch (_: java.io.IOException) {
            null
        } ?: throw ServiceException("Couldn't open that file.")
        if (bytes.size > MAX_BACKUP_BYTES) throw ServiceException("That isn't a ChadHello finance backup.")
        readBackup(String(bytes), password)
    }
    return restoreToServer(backup, serverFor)
}

@Composable
private fun SectionCard(title: String, onTitle: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, (if (onTitle == null) Modifier else Modifier.clickable(onClick = onTitle)).fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Small(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** A name on the left, an amount on the right, and an optional smaller line under the name. */
@Composable
private fun AmountRow(name: String, amount: String, detail: String = "") {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name)
            if (detail.isNotEmpty()) Small(detail)
        }
        Text(amount)
    }
}

/** Net worth across every bank, in each currency the banks use. */
@Composable
private fun NetWorth(data: List<BankData>, banks: Int) {
    val totals = netWorth(data.flatMap { it.accounts })
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text("Net worth", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (totals.isEmpty()) Text("—", style = MaterialTheme.typography.displaySmall)
        totals.forEach { (currency, total) -> Text(signed(total, currency), style = MaterialTheme.typography.displaySmall) }
        Small(if (banks == 1) "1 bank" else "$banks banks")
    }
}

/** A minus sign, not a hyphen, for money owed. */
private fun signed(amount: Double, currency: String) = if (amount < 0) "−" + money(-amount, currency) else money(amount, currency)

/** One bank with its net total, until it's tapped. Then each account, with its own net total. Anything that needs the user shows either way. */
@Composable
private fun BankCard(bank: ShownBank, data: BankData?, busy: Boolean, onSignIn: () -> Unit, onOpen: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val colors = CardDefaults.cardColors(
        containerColor = if (open) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow
    )
    Card(Modifier.fillMaxWidth(), colors = colors) {
        val total = data?.let { netWorth(it.accounts) }.orEmpty().map { (currency, amount) -> signed(amount, currency) }.joinToString(" + ")
        val count = data?.accounts?.size?.let { if (it == 1) "1 account" else "$it accounts" }
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = if (open) "Hide accounts" else "Show accounts") { open = !open }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Badge(bank.name)
            Column(Modifier.weight(1f)) {
                Text(bank.name, style = MaterialTheme.typography.titleMedium)
                Small(count ?: "Not loaded yet. Pull down to refresh.")
            }
            Text(total, style = MaterialTheme.typography.titleMedium)
            Icon(
                painterResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (data != null && (data.needsSignIn || data.problems.isNotEmpty())) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (data.needsSignIn) Button(enabled = !busy, onClick = onSignIn) { Text("Sign in again") }
                data.problems.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        if (open && data != null) {
            data.accounts.forEach { account ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                AccountRow(account) { onOpen(account.id) }
            }
        }
    }
}

/** The bank's first letter in a circle, so banks are easy to tell apart. */
@Composable
private fun Badge(name: String) = Surface(Modifier.size(40.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
    Box(contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** One account in an opened bank: its name and kind, and its net total. Owed amounts are minus, in gray. */
@Composable
private fun AccountRow(account: Account, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Open account", onClick = onClick).padding(start = 68.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(account.name + if (account.mask.isEmpty()) "" else " ••${account.mask}")
            Small(account.kind + if (account.isDebt) " · owed" else "")
        }
        val net = account.net
        Text(
            net?.let { signed(it, account.currency) } ?: "No balance",
            color = if (account.isDebt) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified
        )
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * One account's own screen: its balance, then its holdings and its activity. An account with no holdings opens on
 * its activity, with no tabs.
 */
@Composable
private fun AccountScreen(bankName: String, account: Account, data: BankData, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val holdings = data.holdings.filter { it.accountId == account.id }
    val transactions = data.transactions.filter { it.accountId == account.id }.sortedByDescending { it.date }
    var tab by rememberSaveable(account.id) { mutableStateOf(0) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back to banks") }
        Text(account.name + if (account.mask.isEmpty()) "" else " ••${account.mask}", style = MaterialTheme.typography.titleLarge)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Small("$bankName · ${account.kind}" + if (account.isDebt) " · owed" else "")
        Text(account.net?.let { signed(it, account.currency) } ?: "No balance", style = MaterialTheme.typography.displaySmall)
        val gain = holdings.mapNotNull { it.gain }.takeIf { it.size == holdings.size && it.isNotEmpty() }?.sum()
        if (gain != null) Text(
            signed(gain, account.currency).let { if (gain > 0) "+$it" else it } + " over what you paid",
            style = MaterialTheme.typography.bodyMedium,
            color = if (gain < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
    }
    if (holdings.isNotEmpty()) {
        TabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Holdings") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Activity") })
        }
    }
    if (holdings.isNotEmpty() && tab == 0) holdings.forEach { HoldingCard(it) }
    else if (transactions.isEmpty()) Small("No activity in the last $TRANSACTION_DAYS days.")
    else Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Small("Last $TRANSACTION_DAYS days")
            transactions.forEach { AmountRow(it.name, signedMoney(it), it.date + if (it.pending) ", pending" else "") }
        }
    }
}

/** One holding: ticker, name and quantity, its value, and its gain over cost where Plaid gave the cost. */
@Composable
private fun HoldingCard(holding: Holding) {
    val quantity = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 4 }.format(holding.quantity)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Badge(holding.ticker.ifEmpty { holding.name })
            Column(Modifier.weight(1f)) {
                Text(holding.ticker.ifEmpty { holding.name }, style = MaterialTheme.typography.titleMedium)
                Small((if (holding.ticker.isEmpty()) "" else holding.name + " · ") + "$quantity held")
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(holding.value?.let { money(it, holding.currency) } ?: "No price", style = MaterialTheme.typography.titleMedium)
                holding.gain?.let { gain ->
                    Text(
                        signed(gain, holding.currency).let { if (gain > 0) "+$it" else it },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (gain < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

/** Offers to move what an older version kept on this phone to the server, then to delete the phone's copy. */
@Composable
private fun MoveCard(state: FinanceState, busy: Boolean, onMove: () -> Unit, onDelete: () -> Unit) {
    val environment = state.environment
    val real = environment == PlaidEnvironment.PRODUCTION
    if (!state.hasPhoneCopy(environment)) return
    if (environment !in state.moved) {
        SectionCard(if (real) "Move your banks to your server" else "Move your fake banks to your server") {
            Small(
                "Finance now uses only your server. This phone still has " +
                    (if (real) "your real Plaid keys and these banks" else "your Sandbox keys and these fake banks") +
                    " from an older version of the app. Moving them links nothing again."
            )
            state.phoneBanks(environment).forEach { Text(it.name) }
            Button(enabled = !busy, onClick = onMove) { Text("Move to server") }
        }
    } else {
        SectionCard("This phone still has a copy") {
            Small("Your banks are on your server now. This phone still holds their tokens and your Plaid secret.")
            Button(enabled = !busy, onClick = onDelete) { Text("Delete the phone's copy") }
        }
    }
}

/** Finance's options, in Settings. */
@Composable
private fun FinanceOptions(
    state: FinanceState,
    busy: Boolean,
    onSwitch: (PlaidEnvironment) -> Unit,
    onMissingBank: () -> Unit,
    onOpenBackup: () -> Unit,
    onStartOver: () -> Unit
) {
    PlaidEnvironment.entries.filter { it != state.environment && state.hasKeys(it) }.forEach {
        OptionRow(if (it == PlaidEnvironment.SANDBOX) "Switch to fake banks" else "Switch to real banks", busy) { onSwitch(it) }
    }
    if (state.environment == PlaidEnvironment.PRODUCTION) OptionRow("Check a missing bank", busy, onClick = onMissingBank)
    OptionRow("Restore an old backup", busy, onClick = onOpenBackup)
    OptionRow("Erase Finance on this phone", busy, danger = true, onClick = onStartOver)
}

@Composable
private fun OptionRow(text: String, busy: Boolean, danger: Boolean = false, onClick: () -> Unit) = ListItem(
    headlineContent = { Text(text, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified) },
    colors = rowColors(),
    modifier = Modifier.clickable(enabled = !busy, onClick = onClick)
)

/** Settings' rows for Plaid's keys and each bank. Banks show only while Finance is unlocked. */
@Composable
private fun BankConnections(
    state: FinanceState,
    banks: List<ShownBank>,
    data: Map<String, BankData>,
    busy: Boolean,
    open: Boolean,
    onAdd: () -> Unit,
    onUnlock: () -> Unit,
    onRemove: (ShownBank) -> Unit
) {
    val kinds = listOfNotNull(
        "real".takeIf { PlaidEnvironment.PRODUCTION in state.serverKeys },
        "test".takeIf { PlaidEnvironment.SANDBOX in state.serverKeys }
    )
    ListItem(
        headlineContent = { Text("Plaid keys") },
        supportingContent = { Text(if (kinds.isEmpty()) "Not added" else kinds.joinToString(" and ").replaceFirstChar { it.uppercase() } + " banks") },
        leadingContent = { Icon(painterResource(R.drawable.ic_key), contentDescription = null) },
        trailingContent = { if (kinds.isEmpty()) TextButton(enabled = !busy, onClick = onAdd) { Text("Add") } },
        colors = rowColors()
    )
    if (!open) {
        if (state.serverKeys.isNotEmpty()) ListItem(
            headlineContent = { Text("Banks") },
            supportingContent = { Text("Unlock Finance to see them") },
            leadingContent = { Icon(painterResource(R.drawable.ic_bank), contentDescription = null) },
            trailingContent = { TextButton(onClick = onUnlock) { Text("Unlock") } },
            colors = rowColors()
        )
        return
    }
    banks.forEach { bank ->
        ListItem(
            headlineContent = { Text(bank.name) },
            supportingContent = {
                Text(
                    when {
                        data[bank.id]?.needsSignIn == true -> "Needs you to sign in again"
                        bank.environment == PlaidEnvironment.SANDBOX -> "Fake test bank"
                        else -> "Connected"
                    }
                )
            },
            leadingContent = { Icon(painterResource(R.drawable.ic_bank), contentDescription = null) },
            trailingContent = { TextButton(enabled = !busy, onClick = { onRemove(bank) }) { Text("Remove") } },
            colors = rowColors()
        )
    }
}

@Composable
private fun UnreadableCard(onRetry: () -> Unit, onStartOver: () -> Unit) {
    SectionCard("Can't read your saved accounts") {
        Text("Android couldn't unlock what Finance saved on this phone. Nothing has been deleted, and your banks on your server are safe. Try again, or restart the phone. If that doesn't help, erase Finance on this phone.")
        Button(onClick = onRetry) { Text("Try again") }
        TextButton(onClick = onStartOver) { Text("Erase and start over") }
    }
}

@Composable
private fun ConfirmDialog(title: String, text: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = onConfirm) { Text(action) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
)

@Composable
private fun PasswordDialog(title: String, text: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text)
                PasswordField("Password", password) { password = it }
            }
        },
        confirmButton = { TextButton(enabled = password.isNotEmpty(), onClick = { onConfirm(password) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
)
