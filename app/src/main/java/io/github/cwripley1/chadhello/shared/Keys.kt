package io.github.cwripley1.chadhello.shared

import android.content.Context

/** The services a user can add their own key for. [entry] is the name an older version stored it under on the phone. */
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
 * The Pl@ntNet and Claude keys that older versions of the app kept on this phone, encrypted with a key that never leaves
 * Android's Keystore. Botany only reads them to move them to the server, then deletes them. The file is left out of
 * backups in res/xml. Call these off the main thread.
 */
class OldPhoneKeys(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("claude_key", Context.MODE_PRIVATE)
    private val cipher = PhoneCipher("claude_api_key")

    /** Each key this phone still has. One Android can't decrypt anymore, for example after a restore, is deleted. */
    fun load(): Map<KeyService, String> = KeyService.entries.mapNotNull { service ->
        val saved = preferences.getString(service.entry, null) ?: return@mapNotNull null
        try {
            service to cipher.decrypt(saved)
        } catch (_: Exception) {
            clear(service)
            null
        }
    }.toMap()

    fun clear(service: KeyService) {
        preferences.edit().remove(service.entry).commit()
    }
}
