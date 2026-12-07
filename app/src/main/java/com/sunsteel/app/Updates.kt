package com.sunsteel.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

/** The newest published GitHub release. [apkUrl] is null when the release has no APK attached. */
internal data class Release(val version: String, val notes: String, val apkUrl: String?, val apkSize: Long, val sha256: String?)

/** A failure whose message is written for the lifter, unlike the platform's own network errors. */
internal class UpdateException(message: String) : IOException(message)

/**
 * Updates come from the public GitHub releases of this repo: the APK is downloaded to the cache, checked against the
 * release's SHA-256 digest, and handed to the system installer in a session. The network calls block; run them off the
 * main thread.
 */
internal object Updates {
    private const val LATEST = "https://api.github.com/repos/s-bhatla/SunSteel/releases/latest"
    const val INSTALL_STATUS = "com.sunsteel.app.INSTALL_STATUS"
    const val TOKEN = "token"

    /**
     * Proof that an install status broadcast answers this process's own session. Below Android 13 a runtime receiver
     * is visible to other apps, and the status carries an intent the app starts, so a forged one must be ignored.
     */
    @Volatile var installToken: String? = null
        private set

    fun latest(userAgent: String): Release {
        val connection = connect(LATEST, userAgent, "application/vnd.github+json")
        val body = try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        val json = JSONObject(body)
        val assets = json.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
        return Release(
            version = json.getString("tag_name").removePrefix("v"),
            notes = json.optString("body"),
            apkUrl = apk?.optString("browser_download_url")?.takeIf { it.isNotEmpty() },
            apkSize = apk?.optLong("size") ?: 0L,
            sha256 = apk?.optString("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
        )
    }

    /** "1.10" is newer than "1.9"; a leading "v" and suffixes such as "-beta" are ignored. */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(version: String) = version.trim().removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val next = parts(candidate)
        val installed = parts(current)
        for (index in 0 until maxOf(next.size, installed.size)) {
            val difference = next.getOrElse(index) { 0 } - installed.getOrElse(index) { 0 }
            if (difference != 0) return difference > 0
        }
        return false
    }

    /**
     * Release notes as plain text for a dialog: only the part after a "What's new" heading when there is one (the part
     * before it explains manual installs), with Markdown headings, emphasis and code marks removed and list dashes as bullets.
     */
    fun plainNotes(markdown: String): String {
        val lines = markdown.lines()
        val start = lines.indexOfFirst { it.trim().trimStart('#').trim().startsWith("What's new", ignoreCase = true) }
        return lines.drop(start + 1).joinToString("\n") { raw ->
            val line = raw.trim().trimStart('#').trim()
            val bullet = line.startsWith("- ") || line.startsWith("* ")
            (if (bullet) "• " + line.drop(2) else line).replace("*", "").replace("`", "")
        }.trim()
    }

    /** Streams the APK to [target]. Returns false when [cancelled] turns true before the download completes. */
    fun download(release: Release, target: File, userAgent: String, progress: (Long) -> Unit, cancelled: () -> Boolean): Boolean {
        val url = release.apkUrl ?: throw UpdateException("SunSteel ${release.version} has no APK attached yet. Try again later.")
        val connection = connect(url, userAgent, "application/octet-stream")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        if (cancelled()) return false
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        total += read
                        progress(total)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        val expected = release.sha256 ?: return true
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(expected, ignoreCase = true)) throw UpdateException("The download was damaged on the way. Try again.")
        return true
    }

    /**
     * Copies the APK into an install session and commits it. The status arrives as an [INSTALL_STATUS] broadcast.
     * Once SunSteel has installed itself, Android 12 and later can apply later updates without asking again.
     */
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            try {
                session.openWrite("SunSteel.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val token = UUID.randomUUID().toString().also { installToken = it }
                val status = Intent(INSTALL_STATUS).setPackage(context.packageName).putExtra(TOKEN, token)
                // Mutable, because the installer adds the status and confirmation intent to it.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, status, flags).intentSender)
            } catch (error: Exception) {
                session.abandon()
                throw error
            }
        }
    }

    private fun connect(url: String, userAgent: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", accept)
            if (responseCode !in 200..299) {
                val code = responseCode
                disconnect()
                throw if (code == 404) UpdateException("No SunSteel release is published yet.") else IOException("HTTP $code")
            }
        }
}
