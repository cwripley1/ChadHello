package io.github.cwripley1.chadhello.finance

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

private const val SIGN_UP_PAGE = "https://dashboard.plaid.com/signup"
private const val KEYS_PAGE = "https://dashboard.plaid.com/developers/keys"
private const val API_PAGE = "https://dashboard.plaid.com/developers/api"
private const val TRIAL_PAGE = "https://dashboard.plaid.com/trial-plan"
private const val LAUNCH_PAGE = "https://dashboard.plaid.com/developers/launch-center"

private const val STEPS = 5

/** What the setup steps can ask the screen to do. */
class SetupActions(
    val hasAccount: () -> Unit,
    val saveKeys: (clientId: String, secret: String, environment: PlaidEnvironment) -> Unit,
    val checkPackage: () -> Unit,
    val linkSandbox: () -> Unit,
    val skipSandbox: () -> Unit
)

/** Walks the user through getting their own Plaid account and keys, one step at a time. */
@Composable
fun PlaidSetup(state: FinanceState, busy: Boolean, actions: SetupActions) {
    val step = setupStep(state)
    if (step == SetupStep.DONE) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Step ${step.ordinal + 1} of $STEPS", style = MaterialTheme.typography.labelLarge)
            when (step) {
                SetupStep.ACCOUNT -> AccountStep(actions)
                SetupStep.KEYS -> KeysStep(busy, actions)
                SetupStep.PACKAGE -> PackageStep(busy, actions)
                SetupStep.SANDBOX -> SandboxStep(busy, actions)
                SetupStep.PRODUCTION -> ProductionStep(busy, actions)
                SetupStep.DONE -> Unit
            }
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

@Composable
private fun PageButton(label: String, page: String) {
    val uriHandler = LocalUriHandler.current
    TextButton(onClick = { uriHandler.openUri(page) }) { Text(label) }
}

@Composable
private fun AccountStep(actions: SetupActions) {
    Title("Create a free Plaid account")
    Text("Plaid is the service that reads your banks. You use your own developer account, so nobody else holds your keys.")
    Text(
        "1. Tap Open Plaid and sign up.\n" +
            "2. Open the email Plaid sends you and verify your address.\n" +
            "3. Come back here."
    )
    Small("Plaid's free Trial plan is for people in the US and Canada who don't already have a Plaid account with real bank access.")
    PageButton("Open Plaid", SIGN_UP_PAGE)
    Button(onClick = actions.hasAccount) { Text("I have an account") }
}

@Composable
private fun KeysStep(busy: Boolean, actions: SetupActions) {
    Title("Copy your test keys")
    Text(
        "1. Tap Open Keys page and sign in.\n" +
            "2. Copy the client_id and paste it here.\n" +
            "3. Copy the Sandbox secret and paste it here."
    )
    Small("Sandbox is Plaid's test mode. It uses fake banks and costs nothing.")
    PageButton("Open Keys page", KEYS_PAGE)
    KeyForm(null, PlaidEnvironment.SANDBOX, busy, actions)
}

@Composable
private fun PackageStep(busy: Boolean, actions: SetupActions) {
    val context = LocalContext.current
    Title("Tell Plaid about this app")
    Text("Banks send you back to this app after you sign in, so Plaid needs its package name:")
    SelectionContainer { Text(context.packageName, fontFamily = FontFamily.Monospace) }
    TextButton(onClick = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Package name", context.packageName))
    }) { Text("Copy package name") }
    Text(
        "1. Tap Open API page. In Plaid's menu it's under Build or Developers, then API.\n" +
            "2. Next to Allowed Android package names, tap Configure.\n" +
            "3. Tap Add New Android Package Name, paste it and save.\n" +
            "4. Come back and tap Check."
    )
    PageButton("Open API page", API_PAGE)
    Button(enabled = !busy, onClick = actions.checkPackage) { Text(if (busy) "Checking…" else "Check") }
}

@Composable
private fun SandboxStep(busy: Boolean, actions: SetupActions) {
    Title("Try a fake bank")
    Text(
        "1. Tap Link a fake bank and pick any bank.\n" +
            "2. Sign in with username user_good and password pass_good.\n" +
            "3. If it asks for a code, enter 1234."
    )
    Small("Never type a real bank password in this step.")
    Button(enabled = !busy, onClick = actions.linkSandbox) { Text("Link a fake bank") }
    TextButton(enabled = !busy, onClick = actions.skipSandbox) { Text("Skip") }
}

@Composable
private fun ProductionStep(busy: Boolean, actions: SetupActions) {
    Title("Turn on real banks")
    // Someone can stay on fake banks for a while, so this waits until they want it.
    var open by rememberSaveable { mutableStateOf(false) }
    if (!open) {
        Button(onClick = { open = true }) { Text("Show me how") }
        return
    }
    Text(
        "1. Tap Apply for Trial and fill in the form. Read Plaid's terms before you accept them.\n" +
            "2. Tap Open Launch Center and finish the Link setup steps.\n" +
            "3. When Plaid turns on the Trial, tap Open Keys page and copy the client_id and the Production secret.\n" +
            "4. Paste them here."
    )
    Small(
        "Pick the Trial, not full Production access. Full access is paid, and you can't go back to the Trial afterward. " +
            "The Trial covers $TRIAL_LINKS real banks in total, and removing one doesn't free its place."
    )
    PageButton("Apply for Trial", TRIAL_PAGE)
    PageButton("Open Launch Center", LAUNCH_PAGE)
    PageButton("Open Keys page", KEYS_PAGE)
    KeyForm(null, PlaidEnvironment.PRODUCTION, busy, actions)
}

/** Asks for the client ID too when [savedClientId] is null. */
@Composable
private fun KeyForm(savedClientId: String?, environment: PlaidEnvironment, busy: Boolean, actions: SetupActions) {
    // Plain remember, so the keys aren't written to the app's saved screen state.
    var clientId by remember { mutableStateOf(savedClientId.orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var idProblem by remember { mutableStateOf<String?>(null) }
    var secretProblem by remember { mutableStateOf<String?>(null) }
    val secretLabel = "${environment.label} secret"
    if (savedClientId == null) {
        KeyField("client_id", clientId, idProblem, hidden = false) {
            clientId = it
            idProblem = null
        }
    }
    KeyField(secretLabel, secret, secretProblem, hidden = true) {
        secret = it
        secretProblem = null
    }
    Button(
        enabled = !busy && clientId.isNotBlank() && secret.isNotBlank(),
        onClick = {
            idProblem = plaidKeyProblem("client_id", clientId.trim())
            secretProblem = plaidKeyProblem(secretLabel, secret.trim())
                ?: if (secret.trim() == clientId.trim()) "That's the client_id. Copy the $secretLabel." else null
            if (idProblem == null && secretProblem == null) actions.saveKeys(clientId.trim(), secret.trim(), environment)
        }
    ) { Text(if (busy) "Checking…" else "Check and save") }
    Small("Your server checks the keys with Plaid, then keeps them encrypted. They never come back to this phone.")
}

@Composable
private fun KeyField(label: String, value: String, problem: String?, hidden: Boolean, onChange: (String) -> Unit) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    singleLine = true,
    isError = problem != null,
    supportingText = problem?.let { { Text(it) } },
    visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
    modifier = Modifier.fillMaxWidth()
)
