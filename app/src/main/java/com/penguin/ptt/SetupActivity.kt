package com.penguin.ptt

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Lists what is still missing, why it matters, and a button to each; closes itself when all is done. */
class SetupActivity : Activity() {

    private lateinit var list: LinearLayout
    private var asked = false

    // region lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20))
        root.addView(text("Finish the setup", 26f, Color.WHITE))
        root.addView(text("PTT needs these to work, also with the screen off. Tap each one; it leaves the list when it is done.", 14f, Ui.MUTED))
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        root.addView(list)
        root.addView(Ui.button(this, "Not now") { finish() })
        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(Ui.page(this, scroll))
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        show()
    }
    // endregion lifecycle

    // region list
    private fun show() {
        val missing = Setup.missing(this)
        if (missing.isEmpty()) {
            finish()
            return
        }
        list.removeAllViews()
        missing.forEach { list.addView(card(it)) }
    }

    private fun card(need: Setup.Need): LinearLayout {
        val isOwn = need.id == Setup.SCREEN_OFF
        val made = LinearLayout(this)
        made.orientation = LinearLayout.VERTICAL
        made.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 4))
        made.background = Ui.shape(Ui.CARD, Ui.dp(this, 16).toFloat())
        made.addView(text(need.title, 18f, Color.WHITE))
        made.addView(text(need.help, 14f, Ui.MUTED))
        val buttons = LinearLayout(this)
        buttons.addView(Ui.button(this, if (isOwn) "Turn on" else "Open") { fix(need) })
        if (!need.canCheck) {
            buttons.addView(Ui.button(this, if (isOwn) "No, thanks" else "Done") {
                Setup.confirm(this, need.id)
                show()
            })
        }
        made.addView(buttons)
        val space = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        space.topMargin = Ui.dp(this, 12)
        made.layoutParams = space
        return made
    }

    /** Android asks for the microphone itself, but after a refusal only its settings screen helps. */
    private fun fix(need: Setup.Need) {
        val refused = asked && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        when {
            need.id == Setup.SCREEN_OFF -> {
                Option.SCREEN_KEYS.set(this, true)
                PttService.instance?.optionsChanged()
                show()
            }
            need.id == Setup.MICROPHONE && !refused -> {
                asked = true
                val wanted = listOf(Manifest.permission.RECORD_AUDIO) + if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
                requestPermissions(wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray(), 1)
            }
            else -> Setup.open(this, need)
        }
    }

    private fun text(value: String, size: Float, color: Int): TextView {
        val made = TextView(this)
        made.text = value
        made.textSize = size
        made.setTextColor(color)
        return made
    }
    // endregion list
}
