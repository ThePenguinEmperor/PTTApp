package com.penguin.ptt

import android.app.Activity
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Settings: this device's name, volume key help, hearing yourself and the lock screen talk button. */
class SettingsActivity : Activity() {

    private lateinit var lockBox: CheckBox
    private lateinit var selfBox: CheckBox
    private lateinit var nameField: EditText

    // region lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20))
        root.setBackgroundColor(Ui.BACKGROUND)
        root.addView(text("Settings", 26f, android.graphics.Color.WHITE))
        root.addView(section("YOUR NAME"))
        nameField = EditText(this)
        nameField.isSingleLine = true
        nameField.setTextColor(android.graphics.Color.WHITE)
        nameField.imeOptions = EditorInfo.IME_ACTION_DONE
        nameField.setText(PttService.deviceName(this))
        root.addView(nameField)
        root.addView(text("Others see this name in their member list.", 14f, Ui.MUTED))
        root.addView(section("VOLUME KEYS"))
        root.addView(text("Double tap either volume key and hold the second press to talk, from any app, " +
            "while connected. No setup needed. If a music app is playing, it gets the volume keys instead.", 14f, Ui.MUTED))
        root.addView(section("SOUND"))
        selfBox = CheckBox(this)
        selfBox.text = "Hear myself while talking"
        selfBox.setTextColor(android.graphics.Color.WHITE)
        selfBox.setOnClickListener { PttService.instance?.hearSelf = selfBox.isChecked }
        root.addView(selfBox)
        root.addView(text("Best with headphones; on the speaker it can whistle.", 14f, Ui.MUTED))
        root.addView(section("LOCK SCREEN"))
        lockBox = CheckBox(this)
        lockBox.text = "Talk button on lock screen"
        lockBox.setTextColor(android.graphics.Color.WHITE)
        lockBox.setOnClickListener { PttService.instance?.onLockScreen = lockBox.isChecked }
        root.addView(lockBox)
        root.addView(text("Shows a Talk action in the notification. On Xiaomi also allow lock screen " +
            "notifications for PTT in the phone's notification settings.", 14f, Ui.MUTED))
        root.addView(text(buildLabel(), 12f, Ui.MUTED).apply { setPadding(0, Ui.dp(this@SettingsActivity, 32), 0, 0) })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        lockBox.isChecked = PttService.instance?.onLockScreen == true
        lockBox.isEnabled = PttService.instance != null
        selfBox.isChecked = PttService.instance?.hearSelf == true
        selfBox.isEnabled = PttService.instance != null
    }

    override fun onPause() {
        PttService.setDeviceName(this, nameField.text.toString())
        PttService.instance?.nameChanged()
        super.onPause()
    }
    // endregion lifecycle

    // region views
    private fun buildLabel(): String {
        val info = packageManager.getPackageInfo(packageName, 0)
        val installed = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(info.lastUpdateTime))
        @Suppress("DEPRECATION")
        return "Version " + info.versionName + " (build " + info.versionCode + "), installed " + installed
    }


    private fun text(value: String, size: Float, color: Int): TextView {
        val made = TextView(this)
        made.text = value
        made.textSize = size
        made.setTextColor(color)
        return made
    }

    private fun section(value: String): TextView {
        val made = text(value, 12f, Ui.MUTED)
        made.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 6))
        return made
    }
    // endregion views
}
