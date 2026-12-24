package io.github.cwripley1.chadhello.finance

import io.github.cwripley1.chadhello.shared.ServiceException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val PLAID_VERSION = "2020-09-14"
private const val MAX_TRANSACTIONS = 500

/** Plaid keeps this much history for each new bank. It can't be raised later, so it's the most Plaid allows. */
private const val HISTORY_DAYS = 730

/** Plaid said no. [code] is its error code, and the message is fit to show. Never contains a key or token. */
class PlaidException(val code: String, message: String) : Exception(message)

/** Calls Plaid with the user's own keys. Every call blocks, so make it off the main thread. */
class PlaidClient(private val clientId: String, private val secret: String, private val environment: PlaidEnvironment) {

    /** Throws if Plaid doesn't accept the keys. */
    fun checkKeys() {
        post("/institutions/get", JSONObject().put("count", 1).put("offset", 0).put("country_codes", JSONArray(listOf("US"))))
    }

    fun createLinkToken(userId: String, packageName: String, kind: LinkKind): String =
        post("/link/token/create", linkRequest(userId, packageName, kind)).getString("link_token")

    /** For signing in again at a bank that's already linked, which doesn't use up another link. */
    fun createSignInToken(userId: String, packageName: String, accessToken: String): String =
        post("/link/token/create", signInRequest(userId, packageName, accessToken)).getString("link_token")

    fun exchange(link: PendingLink): LinkedBank {
        val reply = post("/item/public_token/exchange", JSONObject().put("public_token", link.publicToken))
        return LinkedBank(reply.getString("item_id"), link.name, reply.getString("access_token"), link.environment)
    }

    fun accounts(accessToken: String): List<Account> = parseAccounts(post("/accounts/get", token(accessToken)))

    /** The newest transactions between two dates, written like 2026-12-22. */
    fun transactions(accessToken: String, from: String, to: String): List<Transaction> = parseTransactions(
        post(
            "/transactions/get",
            token(accessToken).put("start_date", from).put("end_date", to)
                .put("options", JSONObject().put("count", MAX_TRANSACTIONS).put("offset", 0))
        )
    )

    fun holdings(accessToken: String): List<Holding> = parseHoldings(post("/investments/holdings/get", token(accessToken)))

    fun remove(accessToken: String) {
        post("/item/remove", token(accessToken))
    }

    private fun token(accessToken: String) = JSONObject().put("access_token", accessToken)

    private fun post(path: String, body: JSONObject): JSONObject {
        val (status, reply) = try {
            send(path, body.toString())
        } catch (_: IOException) {
            throw ServiceException("Couldn't reach Plaid. Check your connection and try again.")
        }
        if (status != 200) throw plaidError(status, reply)
        try {
            return JSONObject(reply)
        } catch (_: JSONException) {
            throw ServiceException("Plaid sent an answer this app doesn't understand.")
        }
    }

    private fun send(path: String, body: String): Pair<Int, String> {
        val connection = URL(environment.host + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.instanceFollowRedirects = false // Never pass the keys along to another address.
            connection.setRequestProperty("content-type", "application/json")
            connection.setRequestProperty("Plaid-Version", PLAID_VERSION)
            connection.setRequestProperty("PLAID-CLIENT-ID", clientId)
            connection.setRequestProperty("PLAID-SECRET", secret)
            connection.outputStream.use { it.write(body.toByteArray()) }
            val status = connection.responseCode
            val stream = if (status == 200) connection.inputStream else connection.errorStream
            return status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }
}

private fun baseLinkRequest(userId: String, packageName: String) = JSONObject()
    .put("client_name", "ChadHello")
    .put("language", "en")
    .put("country_codes", JSONArray(listOf("US")))
    .put("user", JSONObject().put("client_user_id", userId))
    .put("android_package_name", packageName)

fun linkRequest(userId: String, packageName: String, kind: LinkKind): JSONObject = baseLinkRequest(userId, packageName)
    .put("products", JSONArray(listOf(kind.product)))
    // One link then covers both, where the bank has both.
    .put("required_if_supported_products", JSONArray(listOf(kind.extra)))
    .put("transactions", JSONObject().put("days_requested", HISTORY_DAYS))

/** Plaid doesn't allow products here. */
fun signInRequest(userId: String, packageName: String, accessToken: String): JSONObject =
    baseLinkRequest(userId, packageName).put("access_token", accessToken)

fun plaidError(status: Int, reply: String): Exception {
    val error = try {
        JSONObject(reply)
    } catch (_: JSONException) {
        JSONObject()
    }
    val code = error.textOrNull("error_code").orEmpty()
    val detail = error.textOrNull("display_message") ?: error.textOrNull("error_message").orEmpty()
    val message = when {
        code == "INVALID_API_KEYS" -> "Plaid didn't accept your keys. Check that the secret matches: Sandbox and Production each have their own."
        code == "ITEM_LOGIN_REQUIRED" -> "This bank needs you to sign in again."
        code == "PRODUCT_NOT_READY" -> "Plaid is still collecting this bank's data. Try again in a few minutes."
        code.endsWith("RATE_LIMIT_EXCEEDED") || code.endsWith("_LIMIT") -> "Plaid says that's too many requests. Try again in a few minutes."
        detail.isNotEmpty() -> "Plaid: ${detail.take(300)}" + if (code.isEmpty()) "" else " ($code)"
        status >= 500 -> "Plaid is having trouble. Try again in a few minutes."
        else -> "Plaid returned an error ($status)."
    }
    return PlaidException(code, message)
}

/** Plaid's error when only its code is known, as from this app's server. */
fun plaidProblem(code: String): PlaidException {
    val known = plaidError(400, JSONObject().put("error_code", code).toString())
    return PlaidException(code, known.message.orEmpty().takeUnless { it.startsWith("Plaid returned") } ?: "Plaid couldn't do that ($code). Try again in a few minutes.")
}

/** Android's optString turns a JSON null into the word "null". */
private fun JSONObject.textOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

private fun JSONObject.numberOrNull(name: String): Double? =
    if (isNull(name)) null else optDouble(name).takeIf { !it.isNaN() }

private fun JSONObject.currency(): String =
    textOrNull("iso_currency_code") ?: textOrNull("unofficial_currency_code").orEmpty()

private fun <T> read(parse: () -> T): T = try {
    parse()
} catch (_: JSONException) {
    throw ServiceException("Plaid sent an answer this app doesn't understand.")
}

fun parseAccounts(reply: JSONObject): List<Account> = read {
    reply.getJSONArray("accounts").objects().map {
        val balances = it.getJSONObject("balances")
        Account(
            id = it.getString("account_id"),
            name = it.textOrNull("name") ?: "Account",
            mask = it.textOrNull("mask").orEmpty(),
            type = it.textOrNull("type").orEmpty(),
            balance = balances.numberOrNull("current") ?: balances.numberOrNull("available"),
            currency = balances.currency()
        )
    }
}

fun parseTransactions(reply: JSONObject): List<Transaction> = read {
    reply.getJSONArray("transactions").objects().map {
        Transaction(
            id = it.getString("transaction_id"),
            accountId = it.getString("account_id"),
            date = it.getString("date"),
            name = it.textOrNull("merchant_name") ?: it.textOrNull("name") ?: "Transaction",
            amount = it.getDouble("amount"),
            currency = it.currency(),
            pending = it.optBoolean("pending")
        )
    }
}

fun parseHoldings(reply: JSONObject): List<Holding> = read {
    val securities = reply.getJSONArray("securities").objects().associateBy { it.getString("security_id") }
    reply.getJSONArray("holdings").objects().map {
        val security = securities[it.getString("security_id")]
        val ticker = security?.textOrNull("ticker_symbol").orEmpty()
        Holding(
            name = security?.textOrNull("name") ?: ticker.ifEmpty { "Unnamed holding" },
            ticker = ticker,
            quantity = it.getDouble("quantity"),
            value = it.numberOrNull("institution_value"),
            costBasis = it.numberOrNull("cost_basis"),
            currency = it.currency()
        )
    }.sortedByDescending { it.value ?: 0.0 }
}
