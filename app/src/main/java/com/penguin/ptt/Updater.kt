package com.penguin.ptt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest

/**
 * Over the air update from the PC app, over WiFi, Tailscale or USB, else from the latest GitHub release.
 * The PC tells its addresses, so one contact at home is enough to find it over Tailscale later.
 * The APK must match the PC's SHA-256, and Android accepts it only when signed with the same key.
 */
class Updater(private val context: Context) {

    /** A newer build on the PC. */
    data class Offer(val versionCode: Long, val size: Long, val sha256: String)

    companion object {
        const val PORT = 8768
        private const val LATEST = "https://api.github.com/repos/ThePenguinEmperor/PTTApp/releases/latest"
        private const val TAG = "PttUpdater"
        const val USB_HOST = "127.0.0.1"
        private const val MAX_BYTES = 100000000L
        private const val AGAIN_MS = 60000L
        private const val GITHUB_MS = 86400000L
        private const val NOTE_ID = 3
        private const val NOTE_CHANNEL = "ptt_update"
        private val HOST = Regex("[A-Za-z0-9.:-]{1,253}")
        @Volatile private var running = false
        private var lastCheck = 0L

        // region rules
        /** True when remote version "1.2.10" (a leading "v" allowed) is above local "1.2.9". */
        fun isNewer(remote: String, local: String): Boolean {
            val a = remote.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
            val b = local.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (diff != 0) return diff > 0
            }
            return false
        }

        /** The offer, or null when it is not newer than current or has an unusable size or checksum. */
        fun offer(versionCode: Long, size: Long, sha256: String, current: Long): Offer? {
            val sha = sha256.lowercase()
            val usable = versionCode > current && size in 1..MAX_BYTES && sha.matches(Regex("[0-9a-f]{64}"))
            return if (usable) Offer(versionCode, size, sha) else null
        }

        /** Addresses to try in order, each once: typed, learned from the PC, built in, then the USB cable. */
        fun hosts(typed: String, learned: String, builtIn: String): List<String> {
            val all = (listOf(typed) + learned.split(',') + builtIn.split(',') + USB_HOST).map { it.trim() }
            return all.filter { it.matches(HOST) }.distinct()
        }
        // endregion rules

        // region settings
        /** Every address the PC may have. */
        fun pcHosts(context: Context): List<String> {
            val learned = context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getString("update_learned", "") ?: ""
            return hosts(host(context), learned, context.getString(R.string.update_hosts))
        }

        /** The PC address typed in Settings, or blank. */
        fun host(context: Context): String {
            val stored = context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getString("update_host", "")
            return stored ?: ""
        }

        /** Saves the PC address. */
        fun setHost(context: Context, value: String) {
            val prefs = context.getSharedPreferences("ptt", Context.MODE_PRIVATE)
            prefs.edit().putString("update_host", value.trim()).apply()
        }

        /** The last result in words. */
        fun status(context: Context): String {
            val stored = context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getString("update_status", "")
            return stored ?: ""
        }

        /** Shows the result of an update; a tap opens what Android still needs from the user. */
        fun notify(context: Context, title: String, text: String, open: Intent) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(NOTE_CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            manager.notify(NOTE_ID, Notification.Builder(context, NOTE_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(PendingIntent.getActivity(context, NOTE_ID, open, flags))
                .setAutoCancel(true)
                .build())
        }
        // endregion settings
    }

    private val prefs = context.getSharedPreferences("ptt", Context.MODE_PRIVATE)

    // region update
    /**
     * Looks for a newer build in the background and installs it.
     * @param now the user asked; otherwise a check within the last minute is enough.
     * @param done called on the worker thread at the end.
     */
    fun check(now: Boolean, done: () -> Unit = {}) {
        val time = System.currentTimeMillis()
        if (running || !now && time - lastCheck < AGAIN_MS) {
            done()
            return
        }
        running = true
        lastCheck = time
        Thread({
            try {
                run()
            } finally {
                running = false
                done()
            }
        }, "ptt-update").start()
    }

    /**
     * Installs a downloaded APK.
     * @param quiet asks Android 12 and later to skip its prompt, which works once PTT has installed itself before.
     */
    fun install(apk: File, quiet: Boolean) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(if (quiet) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("ptt.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val result = Intent(context, SystemEvents::class.java).setAction(SystemEvents.INSTALL).putExtra(SystemEvents.QUIET, quiet)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
        }
    }

    /** Where the last download is kept. */
    fun file(): File {
        val folder = File(context.cacheDir, "update")
        folder.mkdirs()
        return File(folder, "ptt.apk")
    }

    /** Saves the last result in words. */
    fun report(text: String) {
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
        prefs.edit().putString("update_status", "$text ($time)").apply()
    }

    private fun run() {
        report("Checking...")
        for (host in pcHosts(context)) {
            val base = "http://" + (if (host.count { it == ':' } > 1) "[$host]" else host) + ":" + PORT
            val answer = ask(base) ?: continue
            onAnswer(base, answer)
            return
        }
        val time = System.currentTimeMillis()
        if (time - prefs.getLong("github_check", 0L) > GITHUB_MS) {
            prefs.edit().putLong("github_check", time).apply()
            if (fromGithub()) return
        }
        report("The PC was not found")
    }

    private fun ask(base: String): JSONObject? {
        return try {
            JSONObject(fetch("$base/api/phone/app", 2500).toString(Charsets.UTF_8))
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            Log.e(TAG, "answer: " + e.message)
            null
        }
    }

    private fun onAnswer(base: String, answer: JSONObject) {
        val learned = answer.optJSONArray("hosts")
        if (learned != null) {
            val list = (0 until learned.length()).map { learned.optString(it) }
            prefs.edit().putString("update_learned", list.joinToString(",")).apply()
        }
        val found = offer(answer.optLong("version_code"), answer.optLong("size"), answer.optString("sha256"), currentCode())
        if (found == null) {
            report("Up to date")
            return
        }
        try {
            report("Downloading build " + found.versionCode)
            val bytes = fetch(base + "/api/phone/app.apk?v=" + found.versionCode, 5000)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            if (sha != found.sha256) {
                report("The download was damaged, will try again")
                return
            }
            startInstall(bytes, "build " + found.versionCode)
        } catch (e: IOException) {
            Log.e(TAG, "download: " + e.message)
            report("The download failed, will try again")
        }
    }

    private fun fromGithub(): Boolean {
        try {
            val release = JSONObject(fetch(LATEST, 15000).toString(Charsets.UTF_8))
            val local = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
            if (!isNewer(release.getString("tag_name"), local)) {
                return false
            }
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: return false
            startInstall(fetch(apk.getString("browser_download_url"), 15000), release.getString("tag_name"))
            return true
        } catch (e: IOException) {
            Log.e(TAG, "github: " + e.message)
        } catch (e: JSONException) {
            Log.e(TAG, "release: " + e.message)
        }
        return false
    }

    /** Waits for a later check while someone talks, since installing restarts the app. */
    private fun startInstall(apk: ByteArray, label: String) {
        if (PttService.instance?.isVoiceActive() == true) {
            report("Update $label waits until nobody talks")
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            val allow = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
            report("Update $label is ready. Allow PTT to install apps, then check again")
            notify(context, "PTT update ready", "Tap and allow PTT to install apps", allow)
            return
        }
        report("Installing $label")
        file().writeBytes(apk)
        install(file(), true)
    }

    private fun currentCode(): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    private fun fetch(url: String, connectMs: Int): ByteArray {
        val target = URL(url)
        val isUsb = target.host == USB_HOST
        val direct = PttService.instance?.bypass
        val connection = when {
            isUsb -> target.openConnection(Proxy.NO_PROXY)
            direct != null -> direct.openConnection(target, Proxy.NO_PROXY)
            else -> target.openConnection()
        } as HttpURLConnection
        connection.connectTimeout = connectMs
        connection.readTimeout = 30000
        return connection.inputStream.use { it.readBytes() }
    }
    // endregion update
}
