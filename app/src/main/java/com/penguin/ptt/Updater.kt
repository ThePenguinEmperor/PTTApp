package com.penguin.ptt

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Over the air update from the latest GitHub release of this repository.
 * Android always asks the user to confirm the install; the APK must be signed with the same key.
 */
class Updater(private val activity: Activity) {

    companion object {
        const val ACTION = "com.penguin.ptt.INSTALL_STATUS"
        private const val LATEST = "https://api.github.com/repos/ThePenguinEmperor/PTTApp/releases/latest"
        private const val TAG = "PttUpdater"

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

        /** Handles the installer status sent back to MainActivity; shows the confirm screen when asked. */
        fun onStatus(activity: Activity, intent: Intent) {
            if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                activity.startActivity(confirm)
            }
        }
    }

    // region update
    /** Checks for a newer release in the background and starts the install when found. */
    fun check() {
        Thread({ run() }, "ptt-update").start()
    }

    private fun run() {
        try {
            val release = JSONObject(fetch(LATEST).toString(Charsets.UTF_8))
            val local = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "0"
            if (!isNewer(release.getString("tag_name"), local)) {
                return
            }
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: return
            install(fetch(apk.getString("browser_download_url")))
        } catch (e: IOException) {
            Log.e(TAG, "update: " + e.message)
        } catch (e: JSONException) {
            Log.e(TAG, "release: " + e.message)
        }
    }

    private fun fetch(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        return connection.inputStream.use { it.readBytes() }
    }

    private fun install(apk: ByteArray) {
        val installer = activity.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("ptt.apk", 0, apk.size.toLong()).use { it.write(apk) }
            val status = Intent(activity, MainActivity::class.java).setAction(ACTION)
            val pending = PendingIntent.getActivity(activity, 0, status, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }
    // endregion update
}
