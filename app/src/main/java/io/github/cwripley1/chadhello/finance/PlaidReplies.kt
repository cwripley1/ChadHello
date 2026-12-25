package io.github.cwripley1.chadhello.finance

import io.github.cwripley1.chadhello.shared.ServiceException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Plaid said no. [code] is its error code, and the message is fit to show. Never contains a key or token. */
class PlaidException(val code: String, message: String) : Exception(message)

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
            currency = balances.currency(),
            subtype = it.textOrNull("subtype").orEmpty()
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
            currency = it.currency(),
            accountId = it.textOrNull("account_id").orEmpty()
        )
    }.sortedByDescending { it.value ?: 0.0 }
}
