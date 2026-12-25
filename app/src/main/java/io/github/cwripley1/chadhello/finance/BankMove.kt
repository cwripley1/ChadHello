package io.github.cwripley1.chadhello.finance

import io.github.cwripley1.chadhello.shared.ServiceException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Moves the keys and banks an older version of the app kept on this phone to the server, without linking them again,
 * which would use up more of Plaid's real links. [server] decides the environment. [update] changes what
 * [FinanceStore] holds.
 *
 * Every step is safe to repeat: the server saves each bank once, by Plaid's ID for it, and keeps the higher link count.
 */
class BankMove(
    private val server: ServerFinanceRepository,
    private val update: suspend ((FinanceState) -> FinanceState) -> FinanceState
) {
    private val environment = server.environment

    /** Copies the keys, banks and link count, and checks that each bank loads. Only then does the server take over. */
    suspend fun move(): FinanceState = withContext(NonCancellable) {
        moving.withLock {
            copy()
            update { it.copy(moved = it.moved + environment, serverKeys = it.serverKeys + environment) }
        }
    }

    /** Copies and checks everything again, then deletes what the phone held of this kind: tokens and the Plaid secret. */
    suspend fun deletePhoneCopy(): FinanceState = withContext(NonCancellable) {
        moving.withLock {
            if (environment !in update { it }.moved) throw ServiceException("Move your banks to your server first.")
            val checked = copy().map { it.itemId }.toSet()
            update { saved ->
                // A bank restored or linked on the phone meanwhile wasn't checked, so it stays.
                val kept = saved.banks.filterNot { it.environment == environment && it.itemId in checked }
                val real = environment == PlaidEnvironment.PRODUCTION
                val sandboxSecret = if (real) saved.sandboxSecret else ""
                val productionSecret = if (real) "" else saved.productionSecret
                saved.copy(
                    banks = kept,
                    sandboxSecret = sandboxSecret,
                    productionSecret = productionSecret,
                    clientId = if (sandboxSecret.isEmpty() && productionSecret.isEmpty()) "" else saved.clientId
                )
            }
        }
    }

    /** Returns the banks it copied, all of which loaded through the server. */
    private suspend fun copy(): List<LinkedBank> {
        val state = update { it }
        if (state.secret(environment).isNotEmpty()) server.saveKeys(state.clientId, state.secret(environment))
        // A link the phone never finished goes to the server, which can finish it with the keys it now has.
        update { saved -> saved.copy(pending = saved.pending.map { if (it.environment == environment) it.copy(onServer = true) else it }) }
        server.finishPending()
        if (environment == PlaidEnvironment.PRODUCTION) server.addRealLinks(state.productionLinks)
        val banks = state.phoneBanks(environment)
        val failed = banks.filter { bank -> server.load(server.importBank(bank)).accounts.isEmpty() }
        if (failed.isNotEmpty()) {
            throw ServiceException(
                "${failed.joinToString { it.name }} didn't load through your server, so the phone still holds your banks. " +
                    "If a bank asks you to sign in again, do that first. Then try again."
            )
        }
        return banks
    }

    private companion object {
        val moving = Mutex()
    }
}
