package io.github.cwripley1.chadhello.shared

import android.content.Context
import android.util.Log
import java.security.KeyStore

private const val NAME = "finance"

/**
 * Deletes what the app's old Finance tab left on this phone: its saved file, and the Keystore key that encrypted it.
 * It only touches the phone, so Plaid still has any bank linked back then. Safe to repeat. Call it off the main thread.
 */
fun deleteOldFinanceData(context: Context) {
    context.applicationContext.deleteSharedPreferences(NAME)
    try {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(NAME)
    } catch (e: Exception) {
        // The file is gone, so the key opens nothing. It's tried again at the next launch.
        Log.w("ChadHello", "Couldn't delete Finance's old key: ${e.javaClass.simpleName}")
    }
}
