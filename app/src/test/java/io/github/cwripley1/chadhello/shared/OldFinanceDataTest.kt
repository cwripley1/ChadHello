package io.github.cwripley1.chadhello.shared

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OldFinanceDataTest {
    @get:Rule
    val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun saved(file: String) = context.getSharedPreferences(file, Context.MODE_PRIVATE)
    private fun hasKey(alias: String) = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias)

    @Test
    fun openingTheAppDeletesOnlyFinancesOldData() {
        FakeAndroidKeyStore.install()
        saved("finance").edit().putString("state", PhoneCipher("finance").encrypt("made-up")).commit()
        saved("claude_key").edit().putString("plantnet", PhoneCipher("claude_api_key").encrypt("made-up-key")).commit()
        compose.openApp()
        compose.waitUntil(5_000) { !hasKey("finance") }
        assertEquals(emptyMap<String, Any>(), saved("finance").all)
        assertEquals(mapOf(KeyService.PLANTNET to "made-up-key"), OldPhoneKeys(context).load())
    }
}
