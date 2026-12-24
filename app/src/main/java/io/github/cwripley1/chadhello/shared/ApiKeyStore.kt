package io.github.cwripley1.chadhello.shared

import android.content.Context

/** The services a user can add their own key for. [entry] is the name it's stored under. */
enum class KeyService(val label: String, val entry: String, val keysPage: String) {
    PLANTNET("Pl@ntNet", "plantnet", "https://my.plantnet.org/settings/api-key"),
    CLAUDE("Claude", "encrypted", "https://platform.claude.com/settings/keys") // Name kept from 1.0.15.
}

/** Null if this looks like a key for the service, or else what's wrong with it. */
fun keyProblem(service: KeyService, key: String): String? = when (service) {
    KeyService.CLAUDE -> claudeKeyProblem(key)
    KeyService.PLANTNET -> when {
        key.startsWith("sk-ant-") -> "That's a Claude key. This box is for your Pl@ntNet key."
        // Also keeps anything that would break the web address out of it.
        !Regex("[A-Za-z0-9_-]{10,100}").matches(key) -> "That doesn't look like a Pl@ntNet key. Copy only the letters and numbers."
        else -> null
    }
}

private fun claudeKeyProblem(key: String): String? = when {
    key.startsWith("sk-ant-admin") -> "That's an admin key. Create a regular API key instead."
    !Regex("sk-ant-[A-Za-z0-9_-]{20,}").matches(key) -> "That doesn't look like a Claude API key. It should start with sk-ant-."
    else -> null
}

/**
 * Keeps the user's own API keys on this phone, encrypted with a key that never leaves Android's Keystore.
 * The file is left out of backups in res/xml. Call these off the main thread.
 */
class ApiKeyStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("claude_key", Context.MODE_PRIVATE)
    private val cipher = PhoneCipher("claude_api_key")

    fun load(service: KeyService): String? {
        val saved = preferences.getString(service.entry, null) ?: return null
        return try {
            cipher.decrypt(saved)
        } catch (_: Exception) {
            // Android can lose the encryption key, for example after a restore. The user enters theirs again.
            clear(service)
            null
        }
    }

    fun save(service: KeyService, apiKey: String) {
        preferences.edit().putString(service.entry, cipher.encrypt(apiKey)).commit()
    }

    fun clear(service: KeyService) {
        preferences.edit().remove(service.entry).commit()
    }
}
