package md.thomas.openoura.homelab

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.serialization.Serializable
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.diag.Diagnostics
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@Serializable
data class RemoteApkVersion(
    val versionName: String = "",
    val versionCode: Long = 0L,
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val builtAtUtc: String = "",
)

data class AppUpdateCheck(
    val currentVersionName: String,
    val currentVersionCode: Long,
    val remote: RemoteApkVersion,
) {
    val updateAvailable: Boolean
        get() = remote.versionCode > currentVersionCode ||
            (remote.versionCode == currentVersionCode &&
                remote.versionName.isNotBlank() &&
                remote.versionName != currentVersionName)
}

/**
 * Self-updater over the user's private Tailscale homelab hub: reads `/app/version.json`,
 * downloads `/app/OpenHealth.apk`, verifies exact SHA-256 digest before prompting Android's
 * package installer via [FileProvider].
 */
object AppUpdater {
    private const val TAG = "updater"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val MAX_VERSION_JSON_BYTES = 64 * 1024
    private const val MAX_APK_BYTES = 150L * 1024L * 1024L
    private const val AUTH_REJECTED_ERROR =
        "hub rejected login (401): enter hub username and password first"

    fun currentVersion(context: Context): Pair<String, Long> {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        val name = pkg.versionName ?: "0.0.0"
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkg.longVersionCode
        else @Suppress("DEPRECATION") pkg.versionCode.toLong()
        return name to code
    }

    fun parseRemoteVersion(json: String): RemoteApkVersion =
        SummaryJson.decodeFromString(RemoteApkVersion.serializer(), json)

    fun checkForUpdate(context: Context): Result<AppUpdateCheck> {
        val baseUrl = normalizeAndValidateHubUrl(ManziSync.serverUrl(context))
            ?: return Result.failure(IllegalArgumentException("invalid hub URL"))
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$baseUrl/app/version.json").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 15_000
                useCaches = false
                ManziSync.authHeader(context)?.let { setRequestProperty("Authorization", it) }
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                Diagnostics.log(TAG, AUTH_REJECTED_ERROR)
                return Result.failure(IllegalStateException(AUTH_REJECTED_ERROR))
            }
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("hub returned HTTP $code for /app/version.json"))
            }
            val body = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_VERSION_JSON_BYTES) {
                        return Result.failure(IllegalStateException("version.json exceeds 64 KiB limit"))
                    }
                    out.write(buf, 0, n)
                }
                out.toString(Charsets.UTF_8.name())
            }
            val remote = parseRemoteVersion(body)
            if (remote.sha256.length != 64 || remote.versionCode <= 0L) {
                return Result.failure(IllegalStateException("invalid version.json metadata"))
            }
            val (curName, curCode) = currentVersion(context)
            Diagnostics.log(TAG, "checked $baseUrl: current=$curName ($curCode), remote=${remote.versionName} (${remote.versionCode})")
            Result.success(AppUpdateCheck(curName, curCode, remote))
        } catch (t: Throwable) {
            Diagnostics.log(TAG, "update check failed: ${t.message ?: t.javaClass.simpleName}")
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    fun downloadAndVerifyApk(
        context: Context,
        expected: RemoteApkVersion,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Result<File> {
        val baseUrl = normalizeAndValidateHubUrl(ManziSync.serverUrl(context))
            ?: return Result.failure(IllegalArgumentException("invalid hub URL"))
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tmp = File(dir, "OpenHealth.apk.tmp")
        val target = File(dir, "OpenHealth.apk")
        var conn: HttpURLConnection? = null
        return try {
            if (tmp.exists()) tmp.delete()
            conn = (URL("$baseUrl/app/OpenHealth.apk").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                ManziSync.authHeader(context)?.let { setRequestProperty("Authorization", it) }
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                Diagnostics.log(TAG, AUTH_REJECTED_ERROR)
                return Result.failure(IllegalStateException(AUTH_REJECTED_ERROR))
            }
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("APK download failed (HTTP $code)"))
            }
            val totalExpected = conn.contentLengthLong.takeIf { it > 0 } ?: expected.sizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        downloaded += n
                        if (downloaded > MAX_APK_BYTES) {
                            throw IllegalStateException("APK exceeds 150 MiB limit")
                        }
                        output.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        onProgress(downloaded, totalExpected)
                    }
                    output.flush()
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(expected.sha256.trim(), ignoreCase = true)) {
                tmp.delete()
                return Result.failure(
                    IllegalStateException("SHA-256 mismatch (expected ${expected.sha256.take(12)}…, got ${actualSha.take(12)}…)")
                )
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            Diagnostics.log(TAG, "downloaded verified APK ${expected.versionName} (${downloaded} B, sha256=${actualSha.take(12)})")
            Result.success(target)
        } catch (t: Throwable) {
            if (tmp.exists()) tmp.delete()
            Diagnostics.log(TAG, "APK download failed: ${t.message ?: t.javaClass.simpleName}")
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    fun launchInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = android.net.Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settingsIntent)
            throw IllegalStateException("Enable 'Install unknown apps' for OpenHealth, then tap Install again.")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure { err ->
        Diagnostics.log(TAG, "could not launch APK installer: ${err.message ?: err.javaClass.simpleName}")
    }
}
