package io.github.cwripley1.chadhello.finance

import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import kotlin.math.abs

/** Real banks one free Trial plan can link. Removing a bank doesn't give its link back. */
const val TRIAL_LINKS = 10

enum class PlaidEnvironment(val label: String, val host: String) {
    SANDBOX("Sandbox", "https://sandbox.plaid.com"),
    PRODUCTION("Production", "https://production.plaid.com")
}

/** What the user is linking. Plaid lists only banks that support [product], and adds [extra] where it can. */
enum class LinkKind(val label: String, val product: String, val extra: String) {
    BANK("Bank or card", "transactions", "investments"),
    BROKERAGE("Brokerage or retirement", "investments", "transactions")
}

data class Account(val id: String, val name: String, val mask: String, val type: String, val balance: Double?, val currency: String) {
    /** Cards and loans count against the total. */
    val isDebt get() = type == "credit" || type == "loan"
}

/** A positive [amount] is money going out, as Plaid sends it. */
data class Transaction(val id: String, val accountId: String, val date: String, val name: String, val amount: Double, val currency: String, val pending: Boolean)

data class Holding(val name: String, val ticker: String, val quantity: Double, val value: Double?, val costBasis: Double?, val currency: String)

data class BankData(
    val accounts: List<Account> = emptyList(),
    val transactions: List<Transaction> = emptyList(),
    val holdings: List<Holding> = emptyList(),
    /** What couldn't be loaded, in words to show. */
    val problems: List<String> = emptyList(),
    /** The bank wants the user to sign in again. */
    val needsSignIn: Boolean = false
)

/** A linked bank with the token that reads it. Never show or log the token. */
data class LinkedBank(val itemId: String, val name: String, val accessToken: String, val environment: PlaidEnvironment) {
    override fun toString() = "LinkedBank($name)"
}

/**
 * A bank the user has linked whose token hasn't arrived yet. Saved so a dropped connection doesn't waste the link.
 * [onServer] means the server gets the token, not this phone.
 */
data class PendingLink(val publicToken: String, val name: String, val environment: PlaidEnvironment, val onServer: Boolean = false) {
    override fun toString() = "PendingLink($name)"
}

/** Everything Finance keeps on the phone, encrypted as one piece. */
data class FinanceState(
    val userId: String = "",
    val hasAccount: Boolean = false,
    val clientId: String = "",
    val sandboxSecret: String = "",
    val productionSecret: String = "",
    val packageReady: Boolean = false,
    val sandboxDone: Boolean = false,
    val environment: PlaidEnvironment = PlaidEnvironment.SANDBOX,
    val banks: List<LinkedBank> = emptyList(),
    val pending: List<PendingLink> = emptyList(),
    val productionLinks: Int = 0,
    val backedUp: Boolean = true,
    /** New fake banks go through the server. */
    val useServer: Boolean = false,
    /**
     * Where the user pressed Move to server and every bank loaded there. The server then shows and links that
     * kind of bank, and any copy still on the phone is only kept until the user deletes it.
     */
    val moved: Set<PlaidEnvironment> = emptySet()
) {
    fun secret(environment: PlaidEnvironment) = when (environment) {
        PlaidEnvironment.SANDBOX -> sandboxSecret
        PlaidEnvironment.PRODUCTION -> productionSecret
    }

    /** The server links and holds these banks: fake ones once the switch is on, real ones once they've moved. */
    fun onServer(environment: PlaidEnvironment) = when (environment) {
        PlaidEnvironment.SANDBOX -> useServer
        PlaidEnvironment.PRODUCTION -> environment in moved
    }

    /** Someone holds keys for these banks: the phone, or the server after a move. */
    fun hasKeys(environment: PlaidEnvironment) = secret(environment).isNotEmpty() || environment in moved

    /** Banks of this kind whose tokens are on the phone. */
    fun phoneBanks(environment: PlaidEnvironment) = banks.filter { it.environment == environment }

    override fun toString() = "FinanceState" // Holds keys, so never print it.
}

enum class SetupStep { ACCOUNT, KEYS, PACKAGE, SANDBOX, PRODUCTION, DONE }

fun setupStep(state: FinanceState): SetupStep = when {
    state.hasKeys(PlaidEnvironment.PRODUCTION) && state.packageReady -> SetupStep.DONE
    state.sandboxSecret.isEmpty() && !state.hasAccount -> SetupStep.ACCOUNT
    state.sandboxSecret.isEmpty() -> SetupStep.KEYS
    !state.packageReady -> SetupStep.PACKAGE
    !state.sandboxDone -> SetupStep.SANDBOX
    else -> SetupStep.PRODUCTION
}

/** Records a bank the user just linked, before asking for its token. */
fun FinanceState.withPending(link: PendingLink): FinanceState {
    val real = link.environment == PlaidEnvironment.PRODUCTION
    return copy(pending = pending + link, productionLinks = productionLinks + if (real) 1 else 0)
}

fun FinanceState.withBank(link: PendingLink, bank: LinkedBank): FinanceState {
    val real = bank.environment == PlaidEnvironment.PRODUCTION
    return copy(
        pending = pending - link,
        banks = banks.filter { it.itemId != bank.itemId } + bank,
        sandboxDone = sandboxDone || !real,
        backedUp = backedUp && !real
    )
}

/** Adds banks from a backup. Keeps whichever link count is higher, so it never promises links that are gone. */
fun FinanceState.withBackup(backup: TokenBackup): FinanceState {
    val known = banks.map { it.itemId }.toSet()
    return copy(
        banks = banks + backup.banks.filter { it.itemId !in known },
        productionLinks = maxOf(productionLinks, backup.productionLinks)
    )
}

fun FinanceState.toJson(): String = JSONObject()
    .put("user_id", userId)
    .put("has_account", hasAccount)
    .put("client_id", clientId)
    .put("sandbox_secret", sandboxSecret)
    .put("production_secret", productionSecret)
    .put("package_ready", packageReady)
    .put("sandbox_done", sandboxDone)
    .put("environment", environment.name)
    .put("banks", banksToJson(banks))
    .put("pending", JSONArray(pending.map {
        JSONObject().put("public_token", it.publicToken).put("name", it.name).put("environment", it.environment.name).put("on_server", it.onServer)
    }))
    .put("production_links", productionLinks)
    .put("backed_up", backedUp)
    .put("use_server", useServer)
    .put("moved", JSONArray(moved.map { it.name }))
    .toString()

fun financeState(json: String): FinanceState {
    val saved = JSONObject(json)
    return FinanceState(
        userId = saved.getString("user_id"),
        hasAccount = saved.getBoolean("has_account"),
        clientId = saved.getString("client_id"),
        sandboxSecret = saved.getString("sandbox_secret"),
        productionSecret = saved.getString("production_secret"),
        packageReady = saved.getBoolean("package_ready"),
        sandboxDone = saved.getBoolean("sandbox_done"),
        environment = PlaidEnvironment.valueOf(saved.getString("environment")),
        banks = banksFromJson(saved.getJSONArray("banks")),
        pending = saved.getJSONArray("pending").objects().map {
            PendingLink(it.getString("public_token"), it.getString("name"), PlaidEnvironment.valueOf(it.getString("environment")), it.optBoolean("on_server"))
        },
        productionLinks = saved.getInt("production_links"),
        backedUp = saved.getBoolean("backed_up"),
        useServer = saved.optBoolean("use_server"), // Missing before 1.0.34.
        moved = saved.optJSONArray("moved")?.let { names -> (0 until names.length()).map { PlaidEnvironment.valueOf(names.getString(it)) }.toSet() }.orEmpty()
    )
}

fun banksToJson(banks: List<LinkedBank>) = JSONArray(banks.map {
    JSONObject().put("item_id", it.itemId).put("name", it.name).put("access_token", it.accessToken).put("environment", it.environment.name)
})

fun banksFromJson(banks: JSONArray): List<LinkedBank> = banks.objects().map {
    LinkedBank(it.getString("item_id"), it.getString("name"), it.getString("access_token"), PlaidEnvironment.valueOf(it.getString("environment")))
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

/** What's owned minus what's owed, for each currency. Leaves out accounts with no balance. */
fun netWorth(accounts: List<Account>): Map<String, Double> = accounts
    .filter { it.balance != null }
    .groupBy { it.currency }
    .mapValues { (_, group) -> group.sumOf { (it.balance ?: 0.0) * if (it.isDebt) -1 else 1 } }

fun money(amount: Double, currency: String): String {
    val format = NumberFormat.getCurrencyInstance(Locale.US)
    return try {
        format.currency = Currency.getInstance(currency)
        format.format(amount)
    } catch (_: IllegalArgumentException) {
        // Plaid also uses codes that aren't real currencies, such as for crypto.
        "${NumberFormat.getNumberInstance(Locale.US).format(amount)} $currency".trim()
    }
}

/** Money in gets a plus, because Plaid's own signs are the other way around. */
fun signedMoney(transaction: Transaction): String {
    val sign = if (transaction.amount > 0) "-" else if (transaction.amount < 0) "+" else ""
    return sign + money(abs(transaction.amount), transaction.currency)
}

/** Null if it looks right, or else what's wrong with it. */
fun plaidKeyProblem(label: String, key: String): String? = when {
    key.startsWith("access-") || key.startsWith("public-") || key.startsWith("link-") ->
        "That's a Plaid token. Copy the $label from the Keys page."
    !Regex("[A-Za-z0-9]{20,64}").matches(key) -> "That doesn't look like a $label. Copy only the letters and numbers."
    else -> null
}
