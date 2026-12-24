package io.github.cwripley1.chadhello.finance

import io.github.cwripley1.chadhello.shared.ServiceException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Moves the banks this phone holds for one environment to the server, without linking them again, which would use up
 * more of Plaid's real links. [server] decides the environment. [finishPhoneLinks] gets the token for any bank whose
 * link on the phone was cut short. [update] changes what [FinanceStore] holds.
 *
 * Every step is safe to repeat: the server saves each bank once, by Plaid's ID for it, and keeps the higher link count.
 */
class BankMove(
    private val server: ServerFinanceRepository,
    private val finishPhoneLinks: suspend () -> Unit,
    private val update: suspend ((FinanceState) -> FinanceState) -> FinanceState
) {
    private val environment = server.environment

    /** Copies the keys, banks and link count, and checks that each bank loads. Only then does the server take over. */
    suspend fun move(): FinanceState = withContext(NonCancellable) {
        moving.withLock {
            copy()
            update { it.copy(moved = it.moved + environment, useServer = it.useServer || environment == PlaidEnvironment.SANDBOX) }
        }
    }

    /** Copies and checks everything again, then deletes what the phone held. Real banks also lose the phone's Plaid secret. */
    suspend fun deletePhoneCopy(): FinanceState = withContext(NonCancellable) {
        moving.withLock {
            if (environment !in update { it }.moved) throw ServiceException("Move your banks to your server first.")
            val checked = copy().map { it.itemId }.toSet()
            update { saved ->
                // A bank restored or linked on the phone meanwhile wasn't checked, so it stays.
                val kept = saved.banks.filterNot { it.environment == environment && it.itemId in checked }
                val real = environment == PlaidEnvironment.PRODUCTION
                saved.copy(
                    banks = kept,
                    productionSecret = if (real) "" else saved.productionSecret,
                    backedUp = saved.backedUp || (real && kept.none { it.environment == environment })
                )
            }
        }
    }

    /** Returns the banks it copied, all of which loaded through the server. */
    private suspend fun copy(): List<LinkedBank> {
        finishPhoneLinks()
        val state = update { it }
        val waiting = state.pending.filter { !it.onServer && it.environment == environment }
        if (waiting.isNotEmpty()) throw ServiceException("Still linking ${waiting.joinToString { it.name }}. Pull down to finish it, then try again.")
        if (state.secret(environment).isNotEmpty()) server.saveKeys(state)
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
