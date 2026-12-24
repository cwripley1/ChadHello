package io.github.cwripley1.chadhello.finance

import android.content.Context
import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.shared.PhoneCipher
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How far back the transaction list goes. */
const val TRANSACTION_DAYS = 30

/**
 * What the Finance screen needs from Plaid. It never passes out a token, so a version that asks a server
 * can replace [PhoneFinanceRepository] without changing the screen.
 */
interface FinanceRepository {
    /** A one-time token that opens Plaid's own linking screen. */
    suspend fun startLink(kind: LinkKind): String

    /** Like [startLink], for signing in again at a linked bank. */
    suspend fun startSignIn(bankId: String): String

    /** Finishes a link from the token Plaid's screen gave back. */
    suspend fun finishLink(publicToken: String, bankName: String)

    suspend fun load(bankId: String): BankData

    suspend fun remove(bankId: String)
}

/** Android couldn't decrypt what Finance saved. Nothing is deleted until the user chooses to start over. */
class UnreadableStateException : Exception()

/** Keeps [FinanceState] in one encrypted entry. The file is left out of backups in res/xml. */
class FinanceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("finance", Context.MODE_PRIVATE)
    private val cipher = PhoneCipher("finance")

    suspend fun load(): FinanceState = withContext(Dispatchers.IO) { lock.withLock { read() } }

    /** Saves a change and returns the result. Finishes even if the screen closes, so a new token is never lost. */
    suspend fun update(change: (FinanceState) -> FinanceState): FinanceState = withContext(NonCancellable + Dispatchers.IO) {
        lock.withLock { change(read()).also(::write) }
    }

    /** Forgets everything, including keys and tokens. */
    suspend fun startOver(): FinanceState = withContext(NonCancellable + Dispatchers.IO) {
        lock.withLock {
            preferences.edit().clear().commit()
            read()
        }
    }

    private fun read(): FinanceState {
        val saved = preferences.getString(ENTRY, null) ?: return FinanceState(userId = UUID.randomUUID().toString()).also(::write)
        return try {
            financeState(cipher.decrypt(saved))
        } catch (_: Exception) {
            // Deleting it would waste real links, and the problem may pass.
            throw UnreadableStateException()
        }
    }

    private fun write(state: FinanceState) {
        val saved = preferences.edit().putString(ENTRY, cipher.encrypt(state.toJson())).commit()
        if (!saved) throw ServiceException("This phone couldn't save that. Check its free space.")
    }

    private companion object {
        const val ENTRY = "state"
        val lock = Mutex() // Shared, because the screen can be rebuilt while an old save is finishing.
    }
}

/** Calls Plaid straight from the phone with the user's own keys. */
class PhoneFinanceRepository(private val store: FinanceStore, private val packageName: String) : FinanceRepository {

    override suspend fun startLink(kind: LinkKind): String = withContext(Dispatchers.IO) {
        val state = store.load()
        client(state, state.environment).createLinkToken(state.userId, packageName, kind)
    }

    override suspend fun startSignIn(bankId: String): String = withContext(Dispatchers.IO) {
        val state = store.load()
        val bank = bank(state, bankId)
        client(state, bank.environment).createSignInToken(state.userId, packageName, bank.accessToken)
    }

    override suspend fun finishLink(publicToken: String, bankName: String) {
        // The link is already used up by now, so note it before anything can fail.
        store.update { it.withPending(PendingLink(publicToken, bankName, it.environment)) }
        finishPending()
    }

    /** Gets the token for any bank whose link was cut short. Plaid allows it for 30 minutes. */
    suspend fun finishPending() = withContext(NonCancellable + Dispatchers.IO) {
        finishing.withLock {
            val state = store.load()
            state.pending.filterNot { it.onServer }.forEach { link ->
                try {
                    val bank = client(state, link.environment).exchange(link)
                    store.update { it.withBank(link, bank) }
                } catch (e: PlaidException) {
                    if (e.code != "INVALID_PUBLIC_TOKEN") throw e
                    store.update { it.copy(pending = it.pending - link) }
                    throw ServiceException("Linking ${link.name} took too long to finish. You'll need to link it again.")
                }
            }
        }
    }

    override suspend fun load(bankId: String): BankData = withContext(Dispatchers.IO) {
        val state = store.load()
        val bank = bank(state, bankId)
        val client = client(state, bank.environment)
        val (from, to) = dates()
        val problems = mutableListOf<String>()
        var needsSignIn = false

        fun <T> part(read: () -> List<T>): List<T> = try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlaidException) {
            if (e.code == "ITEM_LOGIN_REQUIRED") needsSignIn = true
            else if (e.code !in NOT_OFFERED) problems += e.message.orEmpty()
            emptyList()
        } catch (e: ServiceException) {
            problems += e.message.orEmpty()
            emptyList()
        }

        val accounts = part { client.accounts(bank.accessToken) }
        val transactions = part { client.transactions(bank.accessToken, from, to) }
        val holdings = part { client.holdings(bank.accessToken) }
        BankData(accounts, transactions, holdings, problems.distinct(), needsSignIn)
    }

    override suspend fun remove(bankId: String) {
        withContext(NonCancellable + Dispatchers.IO) {
            val state = store.load()
            val bank = bank(state, bankId)
            try {
                client(state, bank.environment).remove(bank.accessToken)
            } catch (e: PlaidException) {
                // Already gone at Plaid, so only the phone's copy is left to remove.
                if (e.code != "ITEM_NOT_FOUND" && e.code != "INVALID_ACCESS_TOKEN") throw e
            }
            store.update { saved -> saved.copy(banks = saved.banks.filter { it.itemId != bankId }) }
        }
    }

    /** Throws if Plaid doesn't accept the keys, and otherwise saves them. */
    suspend fun saveKeys(clientId: String, secret: String, environment: PlaidEnvironment): FinanceState = withContext(Dispatchers.IO) {
        PlaidClient(clientId, secret, environment).checkKeys()
        store.update {
            when (environment) {
                PlaidEnvironment.SANDBOX -> it.copy(clientId = clientId, sandboxSecret = secret)
                PlaidEnvironment.PRODUCTION -> it.copy(clientId = clientId, productionSecret = secret, environment = environment)
            }
        }
    }

    /** Asks for a link token, which Plaid refuses until it knows this app's package name. Links nothing. */
    suspend fun checkPackage(): FinanceState {
        startLink(LinkKind.BANK)
        return store.update { it.copy(packageReady = true) }
    }

    private fun client(state: FinanceState, environment: PlaidEnvironment): PlaidClient {
        val secret = state.secret(environment)
        if (secret.isEmpty()) throw ServiceException("Add your ${environment.label} secret first.")
        return PlaidClient(state.clientId, secret, environment)
    }

    private fun bank(state: FinanceState, bankId: String) =
        state.banks.firstOrNull { it.itemId == bankId } ?: throw ServiceException("That bank isn't linked anymore.")

    private fun dates(): Pair<String, String> {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val start = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -TRANSACTION_DAYS) }
        return format.format(start.time) to format.format(Date())
    }

    private companion object {
        val finishing = Mutex()

        /** This bank simply doesn't have that kind of data. */
        val NOT_OFFERED = setOf("PRODUCTS_NOT_SUPPORTED", "NO_INVESTMENT_ACCOUNTS", "ADDITIONAL_CONSENT_REQUIRED")
    }
}
