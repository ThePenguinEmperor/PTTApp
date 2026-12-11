package com.penguin.ptt

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Settings: this device's name, volume keys, hearing yourself and the lock screen talk button. */
class SettingsActivity : Activity() {

    private lateinit var keysState: TextView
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
        keysState = text("", 15f, android.graphics.Color.WHITE)
        root.addView(keysState)
        root.addView(text("Double tap either volume key and hold the second press to talk, from any app. " +
            "To turn on: Accessibility, More downloaded services, PTT volume keys, On.", 14f, Ui.MUTED))
        root.addView(Ui.button(this, "Open accessibility settings") { openAccessibility() })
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
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val enabled = (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains("$packageName/")
        keysState.text = if (enabled) "On" else "Off"
        keysState.setTextColor(if (enabled) Ui.IDLE else Ui.LIVE)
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
    private fun openAccessibility() {
        val target = packageName + "/" + KeyService::class.java.name
        val args = Bundle()
        args.putString(":settings:fragment_args_key", target)
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", target)
            .putExtra(":settings:show_fragment_args", args)
        startActivity(intent)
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
