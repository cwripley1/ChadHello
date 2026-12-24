package io.github.cwripley1.chadhello.finance

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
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
import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.signin.AccountStore
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MISSING_BANK_PAGE = "https://dashboard.plaid.com/activity/status/oauth-institutions"
private const val FEW_TRANSACTIONS = 5
private const val MAX_BACKUP_BYTES = 1_000_000

private sealed interface Dialog {
    data class ConfirmLink(val kind: LinkKind) : Dialog
    data class ConfirmRemove(val bank: ShownBank) : Dialog
    data class ConfirmMove(val environment: PlaidEnvironment) : Dialog
    data class ConfirmDeleteCopy(val environment: PlaidEnvironment) : Dialog
    data object ConfirmStartOver : Dialog
    data object NewPassword : Dialog
    data class OldPassword(val file: Uri) : Dialog
}

/** A linked bank on the screen. [onServer] says who holds its token: the server or this phone. */
private data class ShownBank(val id: String, val name: String, val environment: PlaidEnvironment, val onServer: Boolean)

/** [hasSession] is true while the user is signed in to this app's server. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceScreen(hasSession: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { FinanceStore(context) }
    val plaid = remember { PhoneFinanceRepository(store, context.packageName) }
    val account = remember { AccountStore(context) }
    val server = remember { ServerFinanceRepository(context.packageName, account::sessionToken, store::update) }
    val realServer = remember {
        ServerFinanceRepository(context.packageName, account::sessionToken, store::update, environment = PlaidEnvironment.PRODUCTION)
    }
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
    var linkingOnServer by rememberSaveable { mutableStateOf(false) }
    // Plain remember, so the password isn't written to the app's saved screen state.
    var backupPassword by remember { mutableStateOf<String?>(null) }

    // Compose can keep an old copy of a button's action, so the functions below read these when they run, not when they're drawn.
    val signedIn by rememberUpdatedState(hasSession)
    fun serverFor(environment: PlaidEnvironment) = if (environment == PlaidEnvironment.SANDBOX) server else realServer
    /** New banks of the kind on screen go through the server. */
    fun useServer() = state?.let { it.onServer(it.environment) } == true
    /** Once banks have moved, the server shows them, and the phone's copy only waits to be deleted. */
    fun FinanceState.shownPhoneBanks(signedIn: Boolean) = if (environment in moved && signedIn) emptyList() else phoneBanks(environment)
    val banks = state?.let { saved ->
        saved.shownPhoneBanks(hasSession).map { ShownBank(it.itemId, it.name, it.environment, onServer = false) } +
            if (useServer() && hasSession) serverBanks[saved.environment].orEmpty().map { ShownBank(it.id, it.name, saved.environment, onServer = true) } else emptyList()
    }.orEmpty()
    val open = FinanceLock.unlocked || state?.let { it.banks.isEmpty() && !it.useServer && it.moved.isEmpty() } != false

    fun holder(bank: ShownBank): FinanceRepository = if (bank.onServer) serverFor(bank.environment) else plaid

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
            attempt { plaid.finishPending() }
            // Hands over unconfirmed links of both kinds, because the server reads the kind from each link.
            if (signedIn) attempt { server.finishPending() }
            var saved = store.load()
            state = saved
            val environment = saved.environment
            val holder = serverFor(environment)
            val onServer = saved.onServer(environment) && signedIn
            if (onServer) attempt {
                val list = holder.banks()
                serverBanks = serverBanks + (environment to list.banks)
                if (list.unfinished.isNotEmpty()) problem = "Still linking ${list.unfinished.joinToString()}. Pull down to try again."
                if (list.expired.isNotEmpty()) problem = "Linking ${list.expired.joinToString()} took too long to finish. You'll need to link it again."
            }
            // The server counts the real links it makes, so show whichever count is higher.
            if (onServer && environment == PlaidEnvironment.PRODUCTION) attempt {
                val used = realServer.realLinksUsed()
                if (used > saved.productionLinks) saved = store.update { it.copy(productionLinks = maxOf(it.productionLinks, used)) }.also { state = it }
            }
            val current = saved.shownPhoneBanks(signedIn)
            val loading = current.map { bank -> scope.async { bank.itemId to plaid.load(bank.itemId) } } +
                if (onServer) serverBanks[environment].orEmpty().map { bank -> scope.async { bank.id to holder.load(bank.id) } } else emptyList()
            data = loading.awaitAll().toMap()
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
    LaunchedEffect(state?.environment, FinanceLock.unlocked, state == null, state?.useServer, state?.moved, hasSession) {
        val saved = state ?: return@LaunchedEffect
        if (saved.pending.isNotEmpty() || (FinanceLock.unlocked && (saved.banks.isNotEmpty() || saved.useServer || saved.moved.isNotEmpty()))) run { refresh() }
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
                if (state?.banks?.isEmpty() == true) FinanceLock.unlock()
                // Dropping this would waste a real link.
                run(always = true) {
                    if (bankId == null) {
                        val holder = if (linkingOnServer) serverFor(state?.environment ?: PlaidEnvironment.SANDBOX) else plaid
                        holder.finishLink(result.publicToken, result.metadata.institution?.name ?: "Bank")
                    }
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
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { file ->
        val password = backupPassword
        backupPassword = null
        if (file != null) run {
            if (password == null) throw ServiceException("The app restarted, so the backup wasn't written. Try again.")
            state = saveBackup(context, store, file, password)
            notice = "Backup saved. Keep the password somewhere safe, because the file can't be opened without it."
        }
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
        val onServer = useServer()
        val holder = if (onServer) serverFor(state?.environment ?: PlaidEnvironment.SANDBOX) else plaid
        linkingOnServer = onServer
        openPlaid { holder.startLink(kind) }
    }

    fun mover(environment: PlaidEnvironment) = BankMove(serverFor(environment), plaid::finishPending, store::update)

    /** Sends the keys, banks and link count only when the user asks. */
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

    /** Sends the Sandbox keys to the server, only when the user asks. */
    fun startUsingServer() {
        val saved = state ?: return
        if (!hasScreenLock(context)) {
            problem = "Set a screen lock on this phone first. Finance uses it to protect your accounts."
            return
        }
        run {
            server.saveKeys(saved)
            // Finance is already open, so don't lock it because it now has something to protect.
            FinanceLock.unlock()
            state = store.update { it.copy(useServer = true) }
        }
    }

    fun unlock() {
        val intent = unlockIntent(context)
        if (intent == null) problem = "Set a screen lock on this phone to open Finance." else unlockLauncher.launch(intent)
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { if (open && banks.isNotEmpty()) run { refresh() } },
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Finance", style = MaterialTheme.typography.displayMedium)
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            notice?.let { Text(it) }
            val saved = state
            when {
                unreadable -> UnreadableCard(
                    onRetry = {
                        unreadable = false
                        run { state = store.load() }
                    },
                    onStartOver = { dialog = Dialog.ConfirmStartOver }
                )
                saved == null -> Unit
                !open -> {
                    Text("Your accounts are locked.")
                    Button(onClick = ::unlock) { Text("Unlock") }
                }
                else -> {
                    if (banks.isEmpty() && setupStep(saved) != SetupStep.DONE) {
                        Text("All your accounts in one place. The app can't move money.")
                    }
                    if (saved.environment == PlaidEnvironment.SANDBOX && banks.isNotEmpty()) {
                        Text("Test mode: all of this is fake", color = MaterialTheme.colorScheme.primary)
                    }
                    if (banks.isNotEmpty()) {
                        TotalCard(banks.mapNotNull { data[it.id] })
                        banks.forEach { bank ->
                            key(bank.id) {
                                BankCard(
                                    bank, data[bank.id], busy,
                                    onSignIn = {
                                        openPlaid { holder(bank).startSignIn(bank.id).also { signingIn = bank.id } }
                                    },
                                    onRemove = { dialog = Dialog.ConfirmRemove(bank) }
                                )
                            }
                        }
                    }
                    // Above the buttons that link a bank, because it decides where the bank goes.
                    if (saved.packageReady && saved.environment == PlaidEnvironment.SANDBOX && (hasSession || saved.useServer)) {
                        ServerCard(
                            saved.useServer, hasSession, busy,
                            onChange = { on ->
                                if (on) startUsingServer()
                                else run { state = store.update { it.copy(useServer = false, moved = it.moved - PlaidEnvironment.SANDBOX) } }
                            }
                        )
                    }
                    if (hasSession || saved.environment in saved.moved) {
                        MoveCard(
                            saved, hasSession, busy,
                            onMove = { dialog = Dialog.ConfirmMove(saved.environment) },
                            onDelete = { dialog = Dialog.ConfirmDeleteCopy(saved.environment) }
                        )
                    }
                    if (saved.packageReady && saved.hasKeys(saved.environment) && setupStep(saved) != SetupStep.SANDBOX) {
                        LinkCard(saved, busy, ::askToLink)
                    }
                    PlaidSetup(
                        saved, busy,
                        SetupActions(
                            hasAccount = { run { state = store.update { it.copy(hasAccount = true) } } },
                            saveKeys = { id, secret, environment -> run { state = plaid.saveKeys(id, secret, environment) } },
                            checkPackage = { run { state = plaid.checkPackage() } },
                            linkSandbox = { askToLink(LinkKind.BANK) },
                            skipSandbox = { run { state = store.update { it.copy(sandboxDone = true) } } }
                        )
                    )
                    if (banks.isNotEmpty()) TransactionsCard(banks.mapNotNull { data[it.id] })
                    if (setupStep(saved) != SetupStep.ACCOUNT) {
                        OptionsCard(
                            saved, busy,
                            onSwitch = { environment -> run { state = store.update { it.copy(environment = environment) } } },
                            onSaveBackup = { dialog = Dialog.NewPassword },
                            onOpenBackup = { openLauncher.launch(arrayOf("*/*")) },
                            onStartOver = { dialog = Dialog.ConfirmStartOver }
                        )
                    }
                }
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
                    holder(shown.bank).remove(shown.bank.id)
                    data = data - shown.bank.id
                    serverBanks = serverBanks.mapValues { (_, list) -> list.filter { it.id != shown.bank.id } }
                    state = store.load()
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
                    " go to your server, where they're encrypted. Nothing is linked again. Each bank is checked there before the server " +
                    "takes over, and the phone keeps its copy until you delete it.",
                action = "Move",
                onConfirm = {
                    dialog = null
                    moveToServer(shown.environment)
                },
                onDismiss = { dialog = null }
            )
        }
        is Dialog.ConfirmDeleteCopy -> {
            val real = shown.environment == PlaidEnvironment.PRODUCTION
            ConfirmDialog(
                title = "Delete the phone's copy?",
                text = "Each bank is checked on your server once more first. Then this phone deletes their tokens" +
                    (if (real) " and your real Plaid secret" else "") + ". Your banks stay on your server." +
                    if (real) " Any backup file you saved still holds the tokens, so keep it somewhere safe or delete it." else "",
                action = "Delete",
                onConfirm = {
                    dialog = null
                    deletePhoneCopy(shown.environment)
                },
                onDismiss = { dialog = null }
            )
        }
        Dialog.ConfirmStartOver -> ConfirmDialog(
            title = "Erase everything in Finance?",
            text = "This deletes your Plaid keys and linked banks from this phone. Real links you've used stay used, " +
                "and without a backup you'd have to link those banks again." +
                if (state?.let { it.useServer || it.moved.isNotEmpty() } == true) " Banks on your server stay there." else "",
            action = "Erase",
            onConfirm = {
                dialog = null
                run {
                    state = store.startOver()
                    data = emptyMap()
                    unreadable = false
                }
            },
            onDismiss = { dialog = null }
        )
        Dialog.NewPassword -> PasswordDialog(
            title = "Choose a backup password",
            text = "The backup holds the tokens for your linked banks, so use at least $MIN_BACKUP_PASSWORD characters. It leaves out your Plaid keys.",
            confirmTwice = true,
            onConfirm = {
                dialog = null
                backupPassword = it
                saveLauncher.launch("chadhello-finance-backup.json")
            },
            onDismiss = { dialog = null }
        )
        is Dialog.OldPassword -> PasswordDialog(
            title = "Enter the backup's password",
            text = "Banks in the backup are added to the ones already here.",
            confirmTwice = false,
            onConfirm = { password ->
                dialog = null
                run {
                    state = openBackup(context, store, shown.file, password)
                    notice = "Backup restored."
                    if (FinanceLock.unlocked) refresh()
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

private suspend fun saveBackup(context: Context, store: FinanceStore, file: Uri, password: String): FinanceState {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) throw ServiceException("Backups need Android 8 or newer.")
    val state = store.load()
    withContext(Dispatchers.IO) {
        val text = writeBackup(TokenBackup(state.banks, state.productionLinks), password)
        try {
            val stream = context.contentResolver.openOutputStream(file, "wt") ?: throw ServiceException("Couldn't write that file.")
            stream.use { it.write(text.toByteArray()) }
        } catch (_: java.io.IOException) {
            throw ServiceException("Couldn't write that file.")
        }
    }
    // A bank linked in the meantime isn't in the file.
    return store.update { if (it.banks == state.banks) it.copy(backedUp = true) else it }
}

private suspend fun openBackup(context: Context, store: FinanceStore, file: Uri, password: String): FinanceState {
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
    return store.update { it.withBackup(backup) }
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

@Composable
private fun TotalCard(data: List<BankData>) {
    val totals = netWorth(data.flatMap { it.accounts })
    if (totals.isEmpty()) return
    SectionCard("Total") {
        totals.forEach { (currency, total) -> Text(money(total, currency), style = MaterialTheme.typography.headlineMedium) }
    }
}

private fun arrow(open: Boolean) = if (open) "▴" else "▾"

/** One line until it's tapped. Anything that needs the user shows either way. */
@Composable
private fun BankCard(bank: ShownBank, data: BankData?, busy: Boolean, onSignIn: () -> Unit, onRemove: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val total = data?.let { netWorth(it.accounts) }.orEmpty().map { (currency, amount) -> money(amount, currency) }.joinToString(" + ")
            val place = if (bank.onServer) "on your server" else ""
            val count = data?.accounts?.size?.let { if (it == 1) "1 account" else "$it accounts" }.orEmpty()
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide accounts" else "Show accounts") { open = !open }) {
                AmountRow("${bank.name} ${arrow(open)}", total, listOf(count, place).filter { it.isNotEmpty() }.joinToString(", "))
            }
            if (data == null) Small("Not loaded yet. Pull down to refresh.")
            else {
                if (data.needsSignIn) Button(enabled = !busy, onClick = onSignIn) { Text("Sign in again") }
                data.problems.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            if (open) {
                data?.accounts.orEmpty().forEach { account ->
                    AmountRow(
                        account.name + if (account.mask.isEmpty()) "" else " ••${account.mask}",
                        account.balance?.let { money(it, account.currency) } ?: "No balance",
                        if (account.isDebt) "Owed" else ""
                    )
                }
                val holdings = data?.holdings.orEmpty()
                if (holdings.isNotEmpty()) Text("Holdings", style = MaterialTheme.typography.labelLarge)
                holdings.forEach { HoldingRow(it) }
                TextButton(enabled = !busy, onClick = onRemove) { Text("Remove bank") }
            }
        }
    }
}

@Composable
private fun HoldingRow(holding: Holding) {
    val quantity = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 4 }.format(holding.quantity)
    val cost = holding.costBasis?.let { ", cost ${money(it, holding.currency)}" }.orEmpty()
    AmountRow(
        if (holding.ticker.isEmpty()) holding.name else "${holding.ticker}: ${holding.name}",
        holding.value?.let { money(it, holding.currency) } ?: "No price",
        "$quantity held$cost"
    )
}

@Composable
private fun TransactionsCard(data: List<BankData>) {
    var showAll by remember { mutableStateOf(false) }
    val transactions = data.flatMap { it.transactions }.sortedByDescending { it.date }
    if (transactions.isEmpty()) return
    val accounts = data.flatMap { it.accounts }.associateBy { it.id }
    SectionCard("Last $TRANSACTION_DAYS days") {
        (if (showAll) transactions else transactions.take(FEW_TRANSACTIONS)).forEach {
            val account = accounts[it.accountId]?.name?.let { name -> ", $name" }.orEmpty()
            AmountRow(it.name, signedMoney(it), it.date + account + if (it.pending) ", pending" else "")
        }
        if (!showAll && transactions.size > FEW_TRANSACTIONS) {
            TextButton(onClick = { showAll = true }) { Text("Show all ${transactions.size}") }
        }
    }
}

@Composable
private fun LinkCard(state: FinanceState, busy: Boolean, onLink: (LinkKind) -> Unit) {
    val uriHandler = LocalUriHandler.current
    val real = state.environment == PlaidEnvironment.PRODUCTION
    SectionCard(if (real) "Link an account" else "Link a fake account") {
        LinkKind.entries.forEach { kind ->
            Button(enabled = !busy, onClick = { onLink(kind) }, modifier = Modifier.fillMaxWidth()) { Text(kind.label) }
        }
        if (real) {
            Small("${state.productionLinks} of $TRIAL_LINKS real links used")
            TextButton(onClick = { uriHandler.openUri(MISSING_BANK_PAGE) }) { Text("Check a missing bank") }
        } else Small("Log in with user_good and pass_good. The code is 1234.")
    }
}

/** Chooses where new fake banks go. Says what turning it on sends, because that's when the keys leave the phone. */
@Composable
private fun ServerCard(on: Boolean, hasSession: Boolean, busy: Boolean, onChange: (Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().toggleable(on, enabled = !busy, role = Role.Switch, onValueChange = onChange),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Link fake banks through my server", Modifier.weight(1f))
                Switch(checked = on, onCheckedChange = null, enabled = !busy)
            }
            if (!on) Small("Sends your Sandbox keys to your server.")
            else if (!hasSession) Text(SIGN_IN_AGAIN, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Offers to move the banks on screen to the server, then to delete the phone's copy once they've moved. */
@Composable
private fun MoveCard(state: FinanceState, hasSession: Boolean, busy: Boolean, onMove: () -> Unit, onDelete: () -> Unit) {
    val environment = state.environment
    val real = environment == PlaidEnvironment.PRODUCTION
    val onPhone = state.phoneBanks(environment).isNotEmpty() || (real && state.productionSecret.isNotEmpty())
    when {
        environment !in state.moved -> if (onPhone && hasSession) {
            SectionCard(if (real) "Move your banks to your server" else "Move your fake banks to your server") {
                Small(
                    if (real) "Sends your real Plaid keys, these banks and your count of real links to your server. Nothing is linked again."
                    else "Sends your Sandbox keys and these fake banks to your server."
                )
                Button(enabled = !busy, onClick = onMove) { Text("Move to server") }
            }
        }
        !hasSession -> Text(SIGN_IN_AGAIN, color = MaterialTheme.colorScheme.error)
        onPhone -> SectionCard("This phone still has a copy") {
            Small(
                if (real) "Your banks are on your server now. This phone still holds their tokens and your real Plaid secret."
                else "Your fake banks are on your server now. This phone still holds their tokens."
            )
            Button(enabled = !busy, onClick = onDelete) { Text("Delete the phone's copy") }
        }
    }
}

@Composable
private fun OptionsCard(
    state: FinanceState,
    busy: Boolean,
    onSwitch: (PlaidEnvironment) -> Unit,
    onSaveBackup: () -> Unit,
    onOpenBackup: () -> Unit,
    onStartOver: () -> Unit
) {
    var open by rememberSaveable { mutableStateOf(false) }
    SectionCard("Backup and options ${arrow(open)}", onTitle = { open = !open }) {
        if (!state.backedUp) {
            Text(
                "Your real banks aren't backed up. Without a backup, linking them again uses up more links.",
                color = MaterialTheme.colorScheme.error
            )
        }
        if (!open) return@SectionCard
        if (state.banks.isNotEmpty()) TextButton(enabled = !busy, onClick = onSaveBackup) { Text("Save a backup") }
        TextButton(enabled = !busy, onClick = onOpenBackup) { Text("Restore a backup") }
        PlaidEnvironment.entries.filter { it != state.environment && state.hasKeys(it) }.forEach {
            TextButton(enabled = !busy, onClick = { onSwitch(it) }) {
                Text(if (it == PlaidEnvironment.SANDBOX) "Switch to fake banks" else "Switch to real banks")
            }
        }
        TextButton(enabled = !busy, onClick = onStartOver) { Text("Erase and start over") }
    }
}

@Composable
private fun UnreadableCard(onRetry: () -> Unit, onStartOver: () -> Unit) {
    SectionCard("Can't read your saved accounts") {
        Text("Android couldn't unlock what Finance saved. Nothing has been deleted. Try again, or restart the phone. If that doesn't help, start over and restore a backup.")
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
private fun PasswordDialog(title: String, text: String, confirmTwice: Boolean, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val ready = if (confirmTwice) password.length >= MIN_BACKUP_PASSWORD && password == again else password.isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text)
                PasswordField("Password", password) { password = it }
                if (confirmTwice) PasswordField("Password again", again) { again = it }
            }
        },
        confirmButton = { TextButton(enabled = ready, onClick = { onConfirm(password) }) { Text("Continue") } },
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
