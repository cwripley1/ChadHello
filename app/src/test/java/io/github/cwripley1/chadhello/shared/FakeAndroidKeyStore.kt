package io.github.cwripley1.chadhello.shared

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Stands in for Android's Keystore, which Robolectric doesn't have, so [PhoneCipher] works in screen tests.
 * Keys are made up for each test run and kept in memory. Never use this outside tests.
 */
object FakeAndroidKeyStore {
    private const val NAME = "AndroidKeyStore"
    private val keys = ConcurrentHashMap<String, SecretKey>()

    fun install() {
        if (Security.getProvider(NAME) == null) Security.addProvider(FakeProvider())
    }

    private class FakeProvider : Provider(NAME, 1.0, "Fake Android Keystore for tests") {
        init {
            putService(object : Service(this, "KeyStore", NAME, FakeKeyStore::class.java.name, null, null) {
                override fun newInstance(constructorParameter: Any?): Any = FakeKeyStore()
            })
            putService(object : Service(this, "KeyGenerator", "AES", FakeKeyGenerator::class.java.name, null, null) {
                override fun newInstance(constructorParameter: Any?): Any = FakeKeyGenerator()
            })
        }
    }

    private class FakeKeyStore : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCreationDate(alias: String): Date? = if (keys.containsKey(alias)) Date() else null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) {
            keys[alias] = key as SecretKey
        }
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) = throw UnsupportedOperationException()
        override fun engineSetCertificateEntry(alias: String, cert: Certificate) = throw UnsupportedOperationException()
        override fun engineDeleteEntry(alias: String) {
            keys.remove(alias)
        }
        override fun engineAliases(): Enumeration<String> = Collections.enumeration(keys.keys)
        override fun engineContainsAlias(alias: String) = keys.containsKey(alias)
        override fun engineSize() = keys.size
        override fun engineIsKeyEntry(alias: String) = keys.containsKey(alias)
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(cert: Certificate): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    }

    private class FakeKeyGenerator : KeyGeneratorSpi() {
        private var alias: String? = null
        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
            // By name, not a cast: Robolectric loads Android's classes again for each kind of test, and the
            // first test that installs this provider keeps it for the rest.
            alias = params?.let { runCatching { it.javaClass.getMethod("getKeystoreAlias").invoke(it) as String }.getOrNull() }
        }
        override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
        override fun engineGenerateKey(): SecretKey =
            SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES").also { key -> alias?.let { keys[it] = key } }
    }
}
