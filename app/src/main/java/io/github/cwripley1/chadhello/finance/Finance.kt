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

/** [type] and [subtype] are Plaid's, such as "credit" and "credit card". */
data class Account(
    val id: String,
    val name: String,
    val mask: String,
    val type: String,
    val balance: Double?,
    val currency: String,
    val subtype: String = ""
) {
    /** Cards and loans count against the total. */
    val isDebt get() = type == "credit" || type == "loan"

    /** What the account adds to a total: its balance, or minus what's owed on a card or loan. */
    val net get() = balance?.let { if (isDebt) -it else it }

    /** A short word for the kind of account, from Plaid's subtype where it sent one, such as "IRA" or "Credit card". */
    val kind get() = subtype.ifEmpty {
        when (type) {
            "depository" -> "bank account"
            "credit" -> "credit card"
            "investment", "brokerage" -> "investments"
            else -> type
        }
    }.split(" ").joinToString(" ") { if (it in ACRONYMS) it.uppercase() else it }.replaceFirstChar { it.uppercase() }
}

/** Plaid subtype words that are written in capitals. */
private val ACRONYMS = setOf("ira", "hsa", "cd", "401a", "401k", "403b", "457b", "529", "sep", "ugma", "utma", "tfsa", "rrsp", "rrif", "isa", "lira", "lif")

/** A positive [amount] is money going out, as Plaid sends it. */
data class Transaction(val id: String, val accountId: String, val date: String, val name: String, val amount: Double, val currency: String, val pending: Boolean)

/** One position. [accountId] is the account that holds it, or empty in older replies. */
data class Holding(
    val name: String,
    val ticker: String,
    val quantity: Double,
    val value: Double?,
    val costBasis: Double?,
    val currency: String,
    val accountId: String = ""
) {
    /** What it's worth over what it cost, where Plaid sent both. */
    val gain get() = if (value != null && costBasis != null) value - costBasis else null
}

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

/**
 * What Finance keeps on the phone, encrypted as one piece. Plaid keys and bank tokens live on the server. The phone
 * keeps only links that aren't finished yet, so a dropped connection doesn't waste one, and where setup has got to.
 *
 * [clientId], the secrets and [banks] are copies an older version of the app kept here. They only wait for
 * [BankMove] to move them to the server and delete them.
 */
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
    /** The kinds of bank the server has Plaid keys for, as it last said. */
    val serverKeys: Set<PlaidEnvironment> = emptySet(),
    /** Where the user pressed Move to server and every bank this phone held loaded there. */
    val moved: Set<PlaidEnvironment> = emptySet()
) {
    /** An old copy of a secret on this phone. */
    fun secret(environment: PlaidEnvironment) = when (environment) {
        PlaidEnvironment.SANDBOX -> sandboxSecret
        PlaidEnvironment.PRODUCTION -> productionSecret
    }

    /** The server has keys for these banks, or an old copy on this phone is waiting to move there. */
    fun hasKeys(environment: PlaidEnvironment) = environment in serverKeys || environment in moved || secret(environment).isNotEmpty()

    /** Banks of this kind whose old tokens are still on the phone. */
    fun phoneBanks(environment: PlaidEnvironment) = banks.filter { it.environment == environment }

    /** This phone still holds an old copy of keys or tokens of this kind. */
    fun hasPhoneCopy(environment: PlaidEnvironment) =
        phoneBanks(environment).isNotEmpty() || secret(environment).isNotEmpty() || pending.any { !it.onServer && it.environment == environment }

    override fun toString() = "FinanceState" // Can hold keys, so never print it.
}

enum class SetupStep { ACCOUNT, KEYS, PACKAGE, SANDBOX, PRODUCTION, DONE }

fun setupStep(state: FinanceState): SetupStep = when {
    state.hasKeys(PlaidEnvironment.PRODUCTION) && state.packageReady -> SetupStep.DONE
    !state.hasKeys(PlaidEnvironment.SANDBOX) && !state.hasAccount -> SetupStep.ACCOUNT
    !state.hasKeys(PlaidEnvironment.SANDBOX) -> SetupStep.KEYS
    !state.packageReady -> SetupStep.PACKAGE
    !state.sandboxDone -> SetupStep.SANDBOX
    else -> SetupStep.PRODUCTION
}

/** Records a bank the user just linked, before the server gets its token. */
fun FinanceState.withPending(link: PendingLink): FinanceState {
    val real = link.environment == PlaidEnvironment.PRODUCTION
    return copy(pending = pending + link, productionLinks = productionLinks + if (real) 1 else 0)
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
    .put("server_keys", JSONArray(serverKeys.map { it.name }))
    .put("moved", JSONArray(moved.map { it.name }))
    .toString()

fun financeState(json: String): FinanceState {
    val saved = JSONObject(json)
    return FinanceState(
        userId = saved.getString("user_id"),
        hasAccount = saved.getBoolean("has_account"),
        clientId = saved.optString("client_id"),
        sandboxSecret = saved.optString("sandbox_secret"),
        productionSecret = saved.optString("production_secret"),
        packageReady = saved.getBoolean("package_ready"),
        sandboxDone = saved.getBoolean("sandbox_done"),
        environment = PlaidEnvironment.valueOf(saved.getString("environment")),
        banks = banksFromJson(saved.getJSONArray("banks")),
        pending = saved.getJSONArray("pending").objects().map {
            PendingLink(it.getString("public_token"), it.getString("name"), PlaidEnvironment.valueOf(it.getString("environment")), it.optBoolean("on_server"))
        },
        productionLinks = saved.getInt("production_links"),
        // Older versions sent test keys to the server with a switch, which "use_server" remembers.
        serverKeys = environments(saved.optJSONArray("server_keys")) + if (saved.optBoolean("use_server")) setOf(PlaidEnvironment.SANDBOX) else emptySet(),
        moved = environments(saved.optJSONArray("moved"))
    )
}

private fun environments(names: JSONArray?): Set<PlaidEnvironment> =
    names?.let { (0 until it.length()).map { index -> PlaidEnvironment.valueOf(it.getString(index)) }.toSet() }.orEmpty()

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
    .mapValues { (_, group) -> group.sumOf { it.net ?: 0.0 } }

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
