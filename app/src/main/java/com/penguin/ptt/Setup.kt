package com.penguin.ptt

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log

/** What the phone must allow for PTT to work, also with the screen off. */
object Setup {

    /**
     * One thing to allow.
     * @param screens settings screens to try in order; empty when PTT itself does it.
     * @param canCheck false when Android does not tell whether it was done, so the user confirms it.
     */
    class Need(val id: String, val title: String, val help: String, val screens: List<Intent>, val canCheck: Boolean = true)

    const val MICROPHONE = "microphone"
    const val SCREEN_OFF = "screen_off"
    private const val TAG = "PttSetup"
    private const val MIUI_AUTOSTART = 10008
    private const val SECURITY = "com.miui.securitycenter"

    // region needs
    /** Everything still missing, most important first. */
    fun missing(context: Context): List<Need> {
        val app = Uri.parse("package:" + context.packageName)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
        val found = mutableListOf<Need>()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            found += Need(MICROPHONE, "Microphone", "Others can hear you only with this. Pick \"While using the app\".", listOf(details))
        }
        if (!context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            found += Need("notifications", "Notifications", "Shows that PTT is on, who is calling and new versions. Turn on \"Show notifications\".",
                listOf(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName), details))
        }
        if (!context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) {
            @SuppressLint("BatteryLife")
            val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app)
            found += Need("battery", "Run in the background", "Without this Android stops PTT soon after the screen goes off. Tap Allow.", listOf(ask, details))
        }
        if (SilentKeys.isNeeded(context) && !Option.SCREEN_KEYS.isOn(context)) {
            found += Need(SCREEN_OFF, "Volume keys", "This phone's Android gives the volume keys only to apps that play sound. PTT can play silence, " +
                "so volume down, then up, starts talking with the screen off. It uses more battery.", emptyList(), false)
        }
        if (isXiaomi()) {
            found += xiaomi(context, details)
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            found += Need("installs", "Install updates", "Lets PTT install its own new versions. Turn on \"Allow from this source\".",
                listOf(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app), details))
        }
        return found.filter { it.canCheck || !isConfirmed(context, it.id) }
    }

    /** Remembers that the user did something Android does not tell about, or does not want it. */
    fun confirm(context: Context, id: String) {
        context.getSharedPreferences("ptt", Context.MODE_PRIVATE).edit().putBoolean("setup_$id", true).apply()
    }

    /** Opens the first settings screen this phone has. */
    fun open(context: Context, need: Need) {
        for (screen in need.screens) {
            try {
                context.startActivity(screen)
                return
            } catch (e: ActivityNotFoundException) {
                Log.e(TAG, "no screen: " + e.message)
            } catch (e: SecurityException) {
                Log.e(TAG, "closed screen: " + e.message)
            }
        }
    }

    private fun isConfirmed(context: Context, id: String): Boolean {
        return context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getBoolean("setup_$id", false)
    }

    private fun isXiaomi(): Boolean {
        val names = listOf(Build.MANUFACTURER, Build.BRAND).map { it.lowercase() }
        return names.any { it in setOf("xiaomi", "redmi", "poco") }
    }

    private fun xiaomi(context: Context, details: Intent): List<Need> {
        val found = mutableListOf<Need>()
        val autostart = autostart(context)
        if (autostart != AppOpsManager.MODE_ALLOWED) {
            found += Need("autostart", "Xiaomi: Autostart", "Without this PTT stays off after a restart or an update. Find PTT in the list and turn it on.",
                listOf(Intent().setClassName(SECURITY, "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT), details), autostart != null)
        }
        found += Need("saver", "Xiaomi: Battery saver", "Xiaomi closes apps on its own. Pick \"No restrictions\" for PTT, then tap Done here.",
            listOf(Intent().setClassName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                .putExtra("package_name", context.packageName).putExtra("package_label", "PTT"), details), false)
        return found
    }

    /** Xiaomi's own Autostart switch, or null when the phone does not tell. */
    private fun autostart(context: Context): Int? {
        return try {
            val check = AppOpsManager::class.java.getMethod("checkOpNoThrow", Integer.TYPE, Integer.TYPE, String::class.java)
            check.invoke(context.getSystemService(AppOpsManager::class.java), MIUI_AUTOSTART, Process.myUid(), context.packageName) as? Int
        } catch (e: ReflectiveOperationException) {
            Log.e(TAG, "autostart: " + e.message)
            null
        }
    }
    // endregion needs
}
