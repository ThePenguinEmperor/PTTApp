package com.penguin.ptt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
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
 * A newer build is downloaded at once and installed when the user agrees; "later" asks again in LATER_MS or when
 * the app opens next.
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
        private const val HINT_MS = 900000L
        const val LATER_MS = 3 * 3600000L
        const val INSTALL_NOW = "install_now"
        private const val NOTE_ID = 3
        private const val NOTE_CHANNEL = "ptt_update"
        private val HOST = Regex("[A-Za-z0-9.:-]{1,253}")
        @Volatile private var running = false
        private var lastCheck = 0L
        @Volatile private var hinted = 0L
        @Volatile private var hintedAt = 0L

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

        /** This app's build number. */
        fun currentBuild(context: Context): Long {
            return buildOf(context.packageManager.getPackageInfo(context.packageName, 0))
        }

        /** The newest build on this phone, installed or downloaded. */
        fun newest(context: Context): Long {
            return maxOf(currentBuild(context), ready(context))
        }

        /** The downloaded build that waits for the user, or 0. */
        fun ready(context: Context): Long {
            val build = context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getLong("ready_build", 0L)
            return if (build > currentBuild(context)) build else 0L
        }

        /** True when the user should be asked about the downloaded build now. */
        fun isDue(context: Context): Boolean {
            val later = context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getLong("update_later", 0L)
            return ready(context) > 0 && System.currentTimeMillis() >= later
        }

        /** Takes away a notice that is out of date after an update or restart. */
        fun clear(context: Context) {
            if (ready(context) == 0L) {
                context.getSystemService(NotificationManager::class.java).cancel(NOTE_ID)
            }
        }

        /** Asks again after waitMs, or at once for 0. */
        fun postpone(context: Context, waitMs: Long) {
            val until = if (waitMs > 0) System.currentTimeMillis() + waitMs else 0L
            context.getSharedPreferences("ptt", Context.MODE_PRIVATE).edit().putLong("update_later", until).apply()
            if (waitMs > 0) {
                context.getSystemService(NotificationManager::class.java).cancel(NOTE_ID)
                UpdateJob.remind(context, waitMs)
            }
        }

        /** Notifies about the downloaded build, with Install and Later. */
        fun notifyReady(context: Context) {
            val build = ready(context)
            if (build == 0L) {
                return
            }
            val open = Intent(context, MainActivity::class.java).putExtra(INSTALL_NOW, true)
            val later = Intent(context, SystemEvents::class.java).setAction(SystemEvents.LATER)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val install = Notification.Action.Builder(null, "Install", PendingIntent.getActivity(context, NOTE_ID, open, flags)).build()
            val wait = Notification.Action.Builder(null, "Later", PendingIntent.getBroadcast(context, NOTE_ID, later, flags)).build()
            notify(context, "PTT build $build is ready", "Install it now, or in 3 hours", Intent(context, MainActivity::class.java), install, wait)
        }

        @Suppress("DEPRECATION")
        private fun buildOf(info: PackageInfo): Long {
            return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        }

        /** The last result in words. */
        fun status(context: Context): String {
            val stored = context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getString("update_status", "")
            return stored ?: ""
        }

        /** Shows the result of an update; a tap opens what Android still needs from the user. */
        fun notify(context: Context, title: String, text: String, open: Intent, vararg actions: Notification.Action) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(NOTE_CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            manager.notify(NOTE_ID, Notification.Builder(context, NOTE_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(PendingIntent.getActivity(context, NOTE_ID + 100, open, flags))
                .setActions(*actions)
                .setAutoCancel(true)
                .build())
        }
        // endregion settings
    }

    private val prefs = context.getSharedPreferences("ptt", Context.MODE_PRIVATE)

    // region update
    /**
     * Looks for a newer build in the background and downloads it.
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

    /** A member of the channel knows of this build; looks for it unless it was tried within HINT_MS. */
    fun onHint(build: Long) {
        val time = System.currentTimeMillis()
        if (build <= newest(context) || build == hinted && time - hintedAt < HINT_MS) {
            return
        }
        hinted = build
        hintedAt = time
        check(true) {
            if (!running && build > newest(context)) {
                notify(context, "A newer PTT is out", "Open PTT on the same WiFi as the PC to get it", Intent(context, MainActivity::class.java))
            }
        }
    }

    /** Installs the downloaded build; call it from an open screen, since Android may ask the user. */
    fun installReady() {
        if (PttService.instance?.isVoiceActive() == true) {
            report("The update waits until nobody talks")
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            report("Allow PTT to install apps, then try again")
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
            return
        }
        report("Installing build " + ready(context))
        prefs.edit().putBoolean("update_asked", false).apply()
        install(file(), true)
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
        val found = offer(answer.optLong("version_code"), answer.optLong("size"), answer.optString("sha256"), currentBuild(context))
        if (found == null) {
            report("Up to date")
            return
        }
        if (found.versionCode == ready(context) && file().length() == found.size) {
            report("Build " + found.versionCode + " is ready")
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
            keep(bytes)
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
            return keep(fetch(apk.getString("browser_download_url"), 15000))
        } catch (e: IOException) {
            Log.e(TAG, "github: " + e.message)
        } catch (e: JSONException) {
            Log.e(TAG, "release: " + e.message)
        }
        return false
    }

    /** Stores a newer APK, then tells the user and the channel; false when the file is not newer. */
    private fun keep(apk: ByteArray): Boolean {
        prefs.edit().remove("ready_build").commit()
        file().writeBytes(apk)
        val info = context.packageManager.getPackageArchiveInfo(file().path, 0)
        val build = if (info == null) 0L else buildOf(info)
        if (info?.packageName != context.packageName || build <= currentBuild(context)) {
            report("Up to date")
            return false
        }
        prefs.edit().putLong("ready_build", build).putLong("update_later", 0L).commit()
        report("Build $build is ready")
        notifyReady(context)
        PttService.instance?.tellVersion()
        return true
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
