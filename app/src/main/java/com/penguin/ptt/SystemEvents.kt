package com.penguin.ptt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log

/**
 * Connects again after a reboot or an update, and handles the installer's answers.
 * From Android 14 a microphone service may start only from the open app, so there a notification asks for a tap.
 */
class SystemEvents : BroadcastReceiver() {

    companion object {
        const val INSTALL = "com.penguin.ptt.INSTALL_STATUS"
        const val QUIET = "quiet"
        private const val TAG = "PttEvents"
    }

    // region events
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            INSTALL -> onInstall(context, intent)
            Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_BOOT_COMPLETED -> restart(context)
        }
    }

    private fun restart(context: Context) {
        UpdateJob.schedule(context)
        if (!PttService.isOnline(context)) {
            return
        }
        if (Build.VERSION.SDK_INT >= 34) {
            PttService.askReconnect(context)
            return
        }
        try {
            PttService.start(context, false)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "restart: " + e.message)
            PttService.askReconnect(context)
        }
    }

    /** Some phones refuse a quiet install; then it is tried once more with Android's own prompt. */
    private fun onInstall(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val updater = Updater(context)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            updater.report("Tap Install to finish the update")
            Updater.notify(context, "PTT update ready", "Tap to install", confirm)
            context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            Log.e(TAG, "install: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
            updater.report("The update was not installed")
            if (intent.getBooleanExtra(QUIET, false) && status != PackageInstaller.STATUS_FAILURE_ABORTED && updater.file().isFile) {
                updater.install(updater.file(), false)
            }
        }
    }
    // endregion events
}
