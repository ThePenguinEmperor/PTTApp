package com.penguin.ptt

import android.Manifest
import android.app.Activity
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Settings: this device's name, talking, sound and microphone test, lock screen button, battery and updates. */
class SettingsActivity : Activity() {

    private lateinit var lockBox: CheckBox
    private lateinit var selfBox: CheckBox
    private lateinit var readyBox: CheckBox
    private lateinit var batteryButton: Button
    private lateinit var nameField: EditText
    private lateinit var hostField: EditText
    private lateinit var updateText: TextView
    private lateinit var micText: TextView
    private val micTest = MicTest { runOnUiThread { micText.text = it } }
    private val redraw = Runnable { showUpdate() }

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
        addOption(root, Option.SCREEN_KEYS)
        root.addView(Ui.button(this, "Check the setup") { checkSetup() })
        root.addView(section("TALKING"))
        listOf(Option.TALK_LIMIT, Option.TAP_TALK).forEach { addOption(root, it) }
        root.addView(section("SOUND"))
        listOf(Option.FAST, Option.LOUD, Option.EARPIECE, Option.VIBRATE, Option.SILENT).forEach { addOption(root, it) }
        selfBox = CheckBox(this)
        selfBox.text = "Hear myself after talking"
        selfBox.setTextColor(android.graphics.Color.WHITE)
        selfBox.setOnClickListener { PttService.instance?.hearSelf = selfBox.isChecked }
        root.addView(selfBox)
        root.addView(text("Plays your message back when you stop, just as the others get it.", 14f, Ui.MUTED))
        root.addView(Ui.button(this, "Test the microphone") { testMic() })
        micText = text("Speak for 3 seconds and hear how you sound to others.", 14f, Ui.MUTED)
        root.addView(micText)
        root.addView(section("LOCK SCREEN"))
        lockBox = CheckBox(this)
        lockBox.text = "Talk button on lock screen"
        lockBox.setTextColor(android.graphics.Color.WHITE)
        lockBox.setOnClickListener { PttService.instance?.onLockScreen = lockBox.isChecked }
        root.addView(lockBox)
        root.addView(text("Shows a Talk action in the notification. On Xiaomi also allow lock screen " +
            "notifications for PTT in the phone's notification settings.", 14f, Ui.MUTED))
        addBattery(root)
        addUpdates(root)
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.BACKGROUND)
        scroll.addView(root)
        setContentView(Ui.page(this, scroll))
    }

    override fun onResume() {
        super.onResume()
        lockBox.isChecked = PttService.instance?.onLockScreen == true
        lockBox.isEnabled = PttService.instance != null
        selfBox.isChecked = PttService.instance?.hearSelf == true
        selfBox.isEnabled = PttService.instance != null
        readyBox.isChecked = PttService.instance?.alwaysReady == true
        readyBox.isEnabled = PttService.instance != null
        val exempt = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        batteryButton.visibility = if (exempt) View.GONE else View.VISIBLE
        showUpdate()
    }

    override fun onPause() {
        updateText.removeCallbacks(redraw)
        micTest.stop()
        Updater.setHost(this, hostField.text.toString())
        PttService.setDeviceName(this, nameField.text.toString())
        PttService.instance?.nameChanged()
        super.onPause()
    }
    // endregion lifecycle

    // region views
    private fun addOption(root: LinearLayout, option: Option) {
        val box = CheckBox(this)
        box.text = option.label
        box.setTextColor(android.graphics.Color.WHITE)
        box.isChecked = option.isOn(this)
        box.setOnClickListener {
            option.set(this, box.isChecked)
            PttService.instance?.optionsChanged()
        }
        root.addView(box)
        root.addView(text(option.help, 14f, Ui.MUTED))
    }

    private fun checkSetup() {
        if (Setup.missing(this).isEmpty()) {
            Toast.makeText(this, "Everything is set up", Toast.LENGTH_SHORT).show()
        } else {
            startActivity(Intent(this, SetupActivity::class.java))
        }
    }

    private fun testMic() {
        val allowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        when {
            !allowed -> micText.text = "Open PTT and allow the microphone first."
            PttService.instance?.isVoiceActive() == true -> micText.text = "Wait until nobody talks."
            else -> micTest.start()
        }
    }

    private fun addBattery(root: LinearLayout) {
        root.addView(section("BATTERY"))
        root.addView(text("PTT sleeps until someone talks. Let it run in the background, or Android may stop it. " +
            "On Xiaomi also allow Autostart and set battery saver to No restrictions.", 14f, Ui.MUTED))
        batteryButton = Ui.button(this, "Allow in background") { askBattery() }
        root.addView(batteryButton)
        readyBox = CheckBox(this)
        readyBox.text = "Never sleep (uses much more battery)"
        readyBox.setTextColor(android.graphics.Color.WHITE)
        readyBox.setOnClickListener { PttService.instance?.alwaysReady = readyBox.isChecked }
        root.addView(readyBox)
        root.addView(text("Turn on only if this phone misses messages while its screen is off.", 14f, Ui.MUTED))
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        startActivity(ask)
    }

    private fun addUpdates(root: LinearLayout) {
        root.addView(section("UPDATES"))
        root.addView(text("New versions come from your PC, while PTT runs there, on the same WiFi or over Tailscale.", 14f, Ui.MUTED))
        hostField = EditText(this)
        hostField.isSingleLine = true
        hostField.setTextColor(android.graphics.Color.WHITE)
        hostField.setHintTextColor(Ui.MUTED)
        hostField.hint = "PC address (optional)"
        hostField.imeOptions = EditorInfo.IME_ACTION_DONE
        hostField.setText(Updater.host(this))
        root.addView(hostField)
        updateText = text("", 14f, Ui.MUTED)
        root.addView(updateText)
        root.addView(Ui.button(this, "Check for updates") {
            Updater.setHost(this, hostField.text.toString())
            Updater(this).check(true)
            showUpdate()
        })
        root.addView(text(buildLabel(), 12f, Ui.MUTED))
    }

    private fun showUpdate() {
        updateText.text = Updater.status(this)
        updateText.removeCallbacks(redraw)
        updateText.postDelayed(redraw, 1000)
    }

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
