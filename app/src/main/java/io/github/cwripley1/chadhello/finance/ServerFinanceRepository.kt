package io.github.cwripley1.chadhello.finance

import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.signin.SERVER_URL
import io.github.cwripley1.chadhello.signin.requestServer
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** A bank the server holds the token for. [id] means nothing to Plaid. */
data class ServerBank(val id: String, val name: String)

/** [unfinished] and [expired] name links the server couldn't finish yet, or had to give up on. */
class ServerBanks(val banks: List<ServerBank>, val unfinished: List<String>, val expired: List<String>)

const val SIGN_IN_AGAIN = "Your server needs you to sign in again. On the Homes tab, sign out if you're signed in, then sign in with Google."

/**
 * Asks this app's own server to call Plaid, so keys and bank tokens never reach the phone. Each one handles one [environment]:
 * fake or real banks. [token] gives the server session, or null without one. [update] changes what [FinanceStore] holds.
 */
class ServerFinanceRepository(
    private val packageName: String,
    private val token: suspend () -> String?,
    private val update: suspend ((FinanceState) -> FinanceState) -> FinanceState,
    private val address: String = SERVER_URL,
    val environment: PlaidEnvironment = PlaidEnvironment.SANDBOX
) : FinanceRepository {

    /** The server checks the keys with Plaid, then saves them. Throws if Plaid doesn't accept them. */
    suspend fun saveKeys(clientId: String, secret: String) {
        val keys = JSONObject().put("environment", environment.serverName).put("clientId", clientId).put("secret", secret)
        ask("PUT", "/plaid/keys", keys)
    }

    /** The kinds of bank the server has Plaid keys for. */
    suspend fun savedKeys(): Set<PlaidEnvironment> = read(ask("GET", "/plaid/keys")) {
        PlaidEnvironment.entries.filter { optBoolean(it.serverName) }.toSet()
    }

    override suspend fun startLink(kind: LinkKind): String {
        val name = when (kind) {
            LinkKind.BANK -> "bank"
            LinkKind.BROKERAGE -> "brokerage"
        }
        return linkToken("/plaid/link-token", JSONObject().put("kind", name).put("environment", environment.serverName))
    }

    override suspend fun startSignIn(bankId: String): String = linkToken("/plaid/banks/$bankId/link-token", JSONObject())

    private suspend fun linkToken(path: String, body: JSONObject): String = try {
        read(ask("POST", path, body.put("packageName", packageName))) { getString("linkToken") }
    } catch (e: PlaidException) {
        // The server passes on only Plaid's code, and this is what it means here.
        if (e.code != "INVALID_FIELD") throw e
        throw ServiceException("Plaid doesn't know this app yet. In Plaid's dashboard, add $packageName to the allowed Android package names.")
    }

    override suspend fun finishLink(publicToken: String, bankName: String) {
        // The link is already used up by now, so note it before anything can fail.
        update { it.withPending(PendingLink(publicToken, bankName, environment, onServer = true)) }
        finishPending()
    }

    /** Hands the server any finished link it hasn't confirmed. Sending one twice is safe. */
    suspend fun finishPending() = withContext(NonCancellable) {
        finishing.withLock {
            update { it }.pending.filter { it.onServer }.forEach { link ->
                val (status, reply) = send("POST", "/plaid/banks", JSONObject().put("publicToken", link.publicToken).put("name", link.name))
                // The server saves a link before it asks Plaid, so after Plaid's error it's the server that tries again.
                val settled = status == 200 || (status in 400..499 && status != 401) || errorIn(reply) == "plaid_error"
                val fake = status == 200 && link.environment == PlaidEnvironment.SANDBOX
                if (settled) update { it.copy(pending = it.pending - link, sandboxDone = it.sandboxDone || fake) }
                if (status != 200) throw problem(status, reply)
            }
        }
    }

    /** The banks for [environment]. The server lists both kinds, and a server from before real banks only fake ones. */
    suspend fun banks(): ServerBanks = read(ask("GET", "/plaid/banks")) {
        fun names(list: String) = getJSONArray(list).let { names -> (0 until names.length()).map(names::getString) }
        val banks = getJSONArray("banks").objects()
            .filter { it.optString("environment", "sandbox") == environment.serverName }
            .map { ServerBank(it.getString("id"), it.getString("name")) }
        ServerBanks(banks, names("unfinished"), names("expired"))
    }

    /** Hands the server a bank this phone already holds, without linking it again. Returns its id on the server. Safe to repeat. */
    suspend fun importBank(bank: LinkedBank): String {
        require(bank.environment == environment)
        val body = JSONObject().put("accessToken", bank.accessToken).put("name", bank.name)
        return read(ask("POST", "/plaid/banks/import", body)) { getString("id") }
    }

    /** Tells the server how many real links the phone used. The server keeps the higher count, and returns it. */
    suspend fun addRealLinks(used: Int): Int = read(ask("POST", "/plaid/real-links", JSONObject().put("used", used))) { getInt("used") }

    suspend fun realLinksUsed(): Int = read(ask("GET", "/plaid/real-links")) { getInt("used") }

    /** One bank failing is shown on its own card, so it doesn't hide the others. */
    override suspend fun load(bankId: String): BankData = try {
        val reply = read(ask("GET", "/plaid/banks/$bankId")) { this }
        // The server passes on Plaid's own lists, so they're read the same way.
        BankData(
            parseAccounts(reply), parseTransactions(reply), parseHoldings(reply),
            read(reply) { getJSONArray("errors").let { codes -> (0 until codes.length()).map { plaidProblem(codes.getString(it)).message.orEmpty() } } }.distinct(),
            reply.optBoolean("needsSignIn")
        )
    } catch (e: ServiceException) {
        BankData(problems = listOf(e.message.orEmpty()))
    } catch (e: PlaidException) {
        BankData(problems = listOf(e.message.orEmpty()))
    }

    override suspend fun remove(bankId: String) {
        withContext(NonCancellable) { ask("DELETE", "/plaid/banks/$bankId") }
    }

    private suspend fun ask(method: String, path: String, body: JSONObject? = null): JSONObject {
        val (status, reply) = send(method, path, body)
        if (status != 200) throw problem(status, reply)
        return try {
            JSONObject(reply)
        } catch (_: JSONException) {
            throw ServiceException(TROUBLE)
        }
    }

    private suspend fun send(method: String, path: String, body: JSONObject?): Pair<Int, String> {
        val session = token() ?: throw ServiceException(SIGN_IN_AGAIN)
        return try {
            // Long, because the server waits for Plaid.
            requestServer(address + path, method, body?.toString(), session, readTimeout = 60_000)
        } catch (_: IOException) {
            throw ServiceException("Couldn't reach your server. Check your connection and try again.")
        }
    }

    private fun <T> read(reply: JSONObject, parse: JSONObject.() -> T): T = try {
        reply.parse()
    } catch (_: JSONException) {
        throw ServiceException(TROUBLE)
    }

    private fun errorIn(reply: String, name: String = "error"): String = try {
        JSONObject(reply).optString(name)
    } catch (_: JSONException) {
        ""
    }

    private fun problem(status: Int, reply: String): Exception = when (errorIn(reply)) {
        "signed_out" -> ServiceException(SIGN_IN_AGAIN)
        "plaid_error" -> plaidProblem(errorIn(reply, "code"))
        "invalid_keys" -> plaidProblem("INVALID_API_KEYS")
        "no_keys" -> ServiceException(
            if (environment == PlaidEnvironment.SANDBOX) "Your server doesn't have your Plaid test keys. Add them again in Finance's setup."
            else "Your server doesn't have your real Plaid keys. Add your Production secret again in Finance's setup."
        )
        "no_such_bank" -> ServiceException("That bank isn't linked anymore.")
        else -> ServiceException(if (status == 401) SIGN_IN_AGAIN else TROUBLE)
    }

    private val PlaidEnvironment.serverName get() = name.lowercase()

    private companion object {
        const val TROUBLE = "Your server is having trouble. Try again in a few minutes."
        val finishing = Mutex()
    }
}
