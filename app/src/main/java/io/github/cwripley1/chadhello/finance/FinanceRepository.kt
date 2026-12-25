package io.github.cwripley1.chadhello.finance

import android.content.Context
import io.github.cwripley1.chadhello.shared.ServiceException
import io.github.cwripley1.chadhello.shared.PhoneCipher
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How far back the transaction list goes. */
const val TRANSACTION_DAYS = 30

/**
 * What the Finance screen needs from Plaid. It never passes out a token, so the screen never sees one.
 * [ServerFinanceRepository] does it through this app's server.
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

    /** Forgets everything Finance keeps on this phone. What the server holds stays there. */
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
