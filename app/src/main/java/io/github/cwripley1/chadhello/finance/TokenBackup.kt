package io.github.cwripley1.chadhello.finance

import androidx.annotation.RequiresApi
import io.github.cwripley1.chadhello.shared.ServiceException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONException
import org.json.JSONObject

private const val FORMAT = "chadhello-finance"
private const val ITERATIONS = 600_000
private const val MAX_ITERATIONS = 5_000_000 // Keeps a damaged file from freezing the app.
private const val TRANSFORMATION = "AES/GCM/NoPadding"

/**
 * A backup file from an older version of the app: the linked banks and how many real links were used. It leaves out
 * the Plaid keys, which the tokens are useless without. The app no longer writes these, because the server holds the
 * tokens, but it can still restore one to the server.
 */
data class TokenBackup(val banks: List<LinkedBank>, val productionLinks: Int)

/** Hands each bank in [backup] to the server for its kind, without linking it again. Safe to repeat. Returns the number of banks. */
suspend fun restoreToServer(backup: TokenBackup, serverFor: (PlaidEnvironment) -> ServerFinanceRepository): Int {
    if (backup.productionLinks > 0) serverFor(PlaidEnvironment.PRODUCTION).addRealLinks(backup.productionLinks)
    backup.banks.forEach { serverFor(it.environment).importBank(it) }
    return backup.banks.size
}

/** Encrypts a backup in the old format with a password, for tests. Takes about a second on purpose, to slow down guessing. */
@RequiresApi(26)
fun writeBackup(backup: TokenBackup, password: String, iterations: Int = ITERATIONS): String {
    val random = SecureRandom()
    val salt = ByteArray(16).also(random::nextBytes)
    val iv = ByteArray(12).also(random::nextBytes)
    val content = JSONObject()
        .put("banks", banksToJson(backup.banks))
        .put("production_links", backup.productionLinks)
        .toString()
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, passwordKey(password, salt, iterations), GCMParameterSpec(128, iv))
    val encoder = Base64.getEncoder()
    return JSONObject()
        .put("format", FORMAT)
        .put("version", 1)
        .put("iterations", iterations)
        .put("salt", encoder.encodeToString(salt))
        .put("iv", encoder.encodeToString(iv))
        .put("data", encoder.encodeToString(cipher.doFinal(content.toByteArray())))
        .toString()
}

/** Throws [ServiceException], with a message to show, if the file or the password is wrong. */
@RequiresApi(26)
fun readBackup(file: String, password: String): TokenBackup {
    try {
        val outer = JSONObject(file)
        if (outer.optString("format") != FORMAT) throw ServiceException("That isn't a ChadHello finance backup.")
        if (outer.getInt("version") != 1) throw ServiceException("That backup is from a newer version of the app.")
        val iterations = outer.getInt("iterations")
        if (iterations !in 1..MAX_ITERATIONS) throw ServiceException("That backup file is damaged.")
        val decoder = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            passwordKey(password, decoder.decode(outer.getString("salt")), iterations),
            GCMParameterSpec(128, decoder.decode(outer.getString("iv")))
        )
        val content = JSONObject(String(cipher.doFinal(decoder.decode(outer.getString("data")))))
        return TokenBackup(banksFromJson(content.getJSONArray("banks")), content.getInt("production_links"))
    } catch (_: JSONException) {
        throw ServiceException("That isn't a ChadHello finance backup.")
    } catch (_: GeneralSecurityException) {
        throw ServiceException("Wrong password, or the file is damaged.")
    } catch (_: IllegalArgumentException) {
        throw ServiceException("That backup file is damaged.")
    }
}

private fun passwordKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
    val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
    return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
}
