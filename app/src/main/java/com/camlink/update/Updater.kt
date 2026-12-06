package com.camlink.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.camlink.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A newer build published as a GitHub release. */
data class UpdateInfo(
    val build: Int,
    val title: String,
    val notes: String,
    val apkUrl: String,
    /** API URL of the asset; needed instead of [apkUrl] for private repos. */
    val apiAssetUrl: String,
    val sizeBytes: Long,
)

/**
 * Checks this app's GitHub repo for a newer release and installs it.
 *
 * Releases are made by GitHub Actions on every push to main (.github/workflows/release.yml), tagged
 * "build-N" where N is the APK's versionCode. A public repo needs no token. A private repo needs a
 * read-only token, which you enter in the app; it is kept only on the phone.
 */
class Updater(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    var token: String?
        get() = prefs.getString("token", null)?.takeIf { it.isNotBlank() }
        set(v) = prefs.edit().putString("token", v?.trim()).apply()

    val repo: String get() = BuildConfig.UPDATE_REPO
    val currentBuild: Int get() = BuildConfig.VERSION_CODE

    /** Returns the latest release if it is newer than this app, null if up to date. Throws on network errors. */
    fun check(): UpdateInfo? {
        val conn = open("https://api.github.com/repos/$repo/releases/latest", "application/vnd.github+json")
        val code = conn.responseCode
        if (code == 404) throw IOException(
            if (token == null) "No release found at github.com/$repo. If the repo is private, add a token in Updates."
            else "No release found at github.com/$repo (or the token can't read it).",
        )
        if (code != 200) throw IOException("GitHub answered $code ${conn.responseMessage}")
        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val build = json.getString("tag_name").removePrefix("build-").toIntOrNull()
            ?: throw IOException("Latest release tag '${json.getString("tag_name")}' isn't build-N")
        if (build <= currentBuild) return null
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name").endsWith(".apk") }
            ?: throw IOException("Release build-$build has no APK attached yet. Try again in a minute.")
        return UpdateInfo(
            build = build,
            title = json.optString("name").ifBlank { "Build $build" },
            // Release notes are Markdown; show them as plain text.
            notes = json.optString("body").lines()
                .filterNot { it.startsWith("## Install") || it.startsWith("- **Already") || it.startsWith("- **New install") }
                .joinToString("\n") { it.removePrefix("## ").replace("**", "").replace("`", "") }
                .trim(),
            apkUrl = apk.getString("browser_download_url"),
            apiAssetUrl = apk.getString("url"),
            sizeBytes = apk.optLong("size"),
        )
    }

    /** Downloads the APK into the app's cache. [progress] gets 0..1. */
    fun download(u: UpdateInfo, progress: (Float) -> Unit): File {
        val out = File(context.cacheDir, "update-${u.build}.apk")
        context.cacheDir.listFiles { f -> f.name.startsWith("update-") }?.forEach { it.delete() }
        // Private repos: browser URLs need a login, the API asset URL takes the token.
        val conn = if (token != null) open(u.apiAssetUrl, "application/octet-stream") else open(u.apkUrl, null)
        if (conn.responseCode != 200) throw IOException("Download failed: ${conn.responseCode} ${conn.responseMessage}")
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: u.sizeBytes
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    done += n
                    if (total > 0) progress((done.toFloat() / total).coerceAtMost(1f))
                }
            }
        }
        if (u.sizeBytes > 0 && out.length() != u.sizeBytes) throw IOException("Download incomplete (${out.length()} of ${u.sizeBytes} bytes)")
        return out
    }

    /** Android asks once per app before it may install updates. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Hands the APK to Android's installer. Android shows its own "Update CamLink?" confirmation
     * (after the first update it may skip it). The app restarts on the new version.
     */
    fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("camlink.apk", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            val pi = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallResultReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            s.commit(pi.intentSender)
        }
    }

    private fun open(url: String, accept: String?): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "CamLink-Android")
            accept?.let { setRequestProperty("Accept", it) }
            token?.let { setRequestProperty("Authorization", "Bearer $it") }
        }

    companion object {
        /** Installer results, for the screen to show. */
        val installMessages = MutableStateFlow<String?>(null)
    }
}

/** Receives the installer's answer: asks you to confirm, or reports why it failed. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.installMessages.value = "Updated. Reopen CamLink if it didn't restart."
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.installMessages.value = "Update cancelled."
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                Updater.installMessages.value = "This update is signed with a different key than the installed app. " +
                    "Uninstall CamLink once and install the APK from the GitHub release; updates will work after that."
            else -> Updater.installMessages.value =
                "Update failed: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status")
        }
    }
}
