package io.github.cwripley1.chadhello.finance

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How long the user can be in another app, such as their bank's, before Finance locks again. */
private const val AWAY_MILLIS = 2 * 60_000L

/**
 * Hides Finance until the user confirms the phone's own fingerprint, PIN, pattern or password. It's kept only in memory,
 * so closing the app locks it, but turning the phone doesn't.
 */
object FinanceLock {
    var unlocked by mutableStateOf(false)
        private set
    private var leftAt: Long? = null

    fun unlock() {
        unlocked = true
    }

    fun left(now: Long = SystemClock.elapsedRealtime()) {
        leftAt = now
    }

    fun returned(now: Long = SystemClock.elapsedRealtime()) {
        if (leftAt?.let { now - it > AWAY_MILLIS } == true) unlocked = false
        leftAt = null
    }
}

private fun keyguard(context: Context) = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

fun hasScreenLock(context: Context): Boolean = keyguard(context).isDeviceSecure

/** Opens Android's own unlock prompt, or null if the phone has no screen lock. */
@Suppress("DEPRECATION") // The replacement needs another library and doesn't cover every Android version here.
fun unlockIntent(context: Context): Intent? =
    keyguard(context).createConfirmDeviceCredentialIntent("Unlock Finance", "Confirm it's you to see your accounts.")
