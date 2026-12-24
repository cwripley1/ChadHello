package io.github.cwripley1.chadhello.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val RELEASE_APP_ID = "io.github.cwripley1.chadhello"
private const val LATEST_RELEASE_URL = "https://api.github.com/repos/cwripley1/ChadHello/releases/latest"
private const val DOWNLOAD_PREFIX = "https://github.com/cwripley1/ChadHello/releases/download/"
private const val APK_NAME = "ChadHello.apk"

data class AppUpdate(val version: String, val versionCode: Long, val url: String, val size: Long, val sha256: String)

/** The release in a GitHub "latest release" response, or null if it has no APK this app can check. */
fun parseRelease(json: String): AppUpdate? {
    val release = JSONObject(json)
    val version = release.optString("tag_name").removePrefix("v")
    // Releases are 1.0.<version code>; see versionName in app/build.gradle.kts.
    val versionCode = version.substringAfterLast('.').toLongOrNull() ?: return null
    val assets = release.optJSONArray("assets") ?: return null
    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
        .firstOrNull { it.optString("name") == APK_NAME } ?: return null
    val url = apk.optString("browser_download_url")
    val digest = apk.optString("digest")
    if (!url.startsWith(DOWNLOAD_PREFIX) || !digest.startsWith("sha256:")) return null
    return AppUpdate(version, versionCode, url, apk.optLong("size"), digest.removePrefix("sha256:").lowercase())
}

/** A newer release than this one, or null. Debug and staging builds never update: they have other app IDs. */
suspend fun findUpdate(context: Context): AppUpdate? = withContext(Dispatchers.IO) {
    if (context.packageName != RELEASE_APP_ID) return@withContext null
    val installed = PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))
    val json = open(LATEST_RELEASE_URL) { it.inputStream.bufferedReader().use { reader -> reader.readText() } }
    parseRelease(json)?.takeIf { it.versionCode > installed }
}

/**
 * Downloads and installs an update. Android closes the app when it succeeds, so this normally returns only
 * by throwing. Android itself rejects an APK signed with a different key.
 */
suspend fun installUpdate(context: Context, update: AppUpdate) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    params.setAppPackageName(context.packageName)
    // The tap on Update is the go-ahead, so skip Android's second prompt where it allows that.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
    }
    val sessionId = withContext(Dispatchers.IO) { installer.createSession(params) }
    try {
        installer.openSession(sessionId).use { session ->
            withContext(Dispatchers.IO) { download(update, session) }
            commit(context, session, sessionId)
        }
    } catch (e: Throwable) {
        runCatching { installer.abandonSession(sessionId) }
        throw e
    }
}

private suspend fun download(update: AppUpdate, session: PackageInstaller.Session) {
    val job = coroutineContext
    val hash = MessageDigest.getInstance("SHA-256")
    open(update.url) { connection ->
        session.openWrite(APK_NAME, 0, update.size).use { output ->
            connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    job.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    hash.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
            }
            session.fsync(output)
        }
    }
    val actual = hash.digest().joinToString("") { "%02x".format(it) }
    if (actual != update.sha256) throw IOException("The download was damaged. Try again.")
}

private suspend fun commit(context: Context, session: PackageInstaller.Session, sessionId: Int) {
    val app = context.applicationContext
    val action = "$RELEASE_APP_ID.UPDATE_STATUS"
    suspendCancellableCoroutine { continuation ->
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(received: Context, intent: Intent) {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        ?.let { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    return
                }
                if (!continuation.isActive) return
                app.unregisterReceiver(this)
                when (status) {
                    PackageInstaller.STATUS_SUCCESS -> continuation.resume(Unit)
                    PackageInstaller.STATUS_FAILURE_ABORTED ->
                        continuation.resumeWithException(IOException("Update canceled."))
                    else -> continuation.resumeWithException(
                        IOException(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android couldn't install it.")
                    )
                }
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        continuation.invokeOnCancellation { runCatching { app.unregisterReceiver(receiver) } }
        // Mutable because Android adds the status to it.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val result = PendingIntent.getBroadcast(
            app, sessionId, Intent(action).setPackage(app.packageName), PendingIntent.FLAG_UPDATE_CURRENT or mutable
        )
        session.commit(result.intentSender)
    }
}

private inline fun <T> open(url: String, read: (HttpURLConnection) -> T): T {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 30_000
        if (connection.responseCode != 200) throw IOException("GitHub returned ${connection.responseCode}")
        return read(connection)
    } finally {
        connection.disconnect()
    }
}
