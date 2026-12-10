package com.penguin.ptt

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView

/**
 * The only screen: channel picker, member list and the push to talk button.
 * Built in code, no layouts.
 */
class MainActivity : Activity() {

    companion object {
        private const val NET_ITEM = 9
    }

    private lateinit var picker: Spinner
    private lateinit var address: EditText
    private lateinit var info: TextView
    private lateinit var keysButton: Button
    private lateinit var talkButton: Button
    private lateinit var rows: ArrayAdapter<Member>

    // region lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        Updater(this).check()
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startService()
        } else {
            requestPermissions(needed.toTypedArray(), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startService()
        } else {
            info.text = "Microphone permission is needed to talk."
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Updater.ACTION) {
            Updater.onStatus(this, intent)
        }
    }

    override fun onResume() {
        super.onResume()
        val service = PttService.instance
        service?.onChange = { refresh() }
        if (service != null) {
            address.setText(service.netName)
            picker.setSelection(currentItem(service), false)
        }
        refresh()
    }

    override fun onPause() {
        PttService.instance?.onChange = null
        super.onPause()
    }

    private fun startService() {
        startForegroundService(Intent(this, PttService::class.java))
        talkButton.post { onResume() }
    }
    // endregion lifecycle

    // region screen
    private fun buildScreen() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(32, 32, 32, 32)
        val items = (1..9).map { "WiFi channel $it" } + listOf("Internet channel")
        picker = Spinner(this)
        picker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        picker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                onPick(position)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        address = EditText(this)
        address.hint = "Channel name, same on every phone"
        address.isSingleLine = true
        address.imeOptions = EditorInfo.IME_ACTION_GO
        address.visibility = View.GONE
        address.setOnEditorActionListener { _, _, _ -> onPick(NET_ITEM); true }
        info = TextView(this)
        keysButton = Button(this)
        keysButton.text = "Enable volume keys"
        keysButton.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        rows = MemberAdapter()
        val list = ListView(this)
        list.adapter = rows
        list.setOnItemClickListener { _, _, position, _ -> onMemberTap(position) }
        talkButton = Button(this)
        talkButton.text = "PUSH TO TALK"
        talkButton.textSize = 24f
        talkButton.setOnTouchListener { _, event -> onTalkTouch(event) }
        root.addView(picker)
        root.addView(address)
        root.addView(info)
        root.addView(keysButton)
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(talkButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 360))
        setContentView(root)
    }

    private fun refresh() {
        val service = PttService.instance
        keysButton.visibility = if (keysEnabled()) View.GONE else View.VISIBLE
        if (service == null) {
            return
        }
        info.text = when (service.mode) {
            Link.NET -> "Internet channel \"" + service.netName + "\". Voice goes phone to phone."
            else -> "Tap vol-down, then hold vol-up to talk from anywhere. Tap a member to mute."
        }
        talkButton.setBackgroundColor(if (service.talking) Color.rgb(200, 40, 40) else Color.rgb(60, 60, 60))
        talkButton.setTextColor(Color.WHITE)
        talkButton.text = if (service.talking) "TALKING..." else "PUSH TO TALK"
        rows.clear()
        rows.addAll(service.members.list(System.currentTimeMillis()))
    }

    private fun keysEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabled.contains(packageName + "/")
    }
    // endregion screen

    // region input
    private fun currentItem(service: PttService): Int {
        return if (service.mode == Link.NET) NET_ITEM else service.channel - 1
    }

    private fun onPick(position: Int) {
        val service = PttService.instance ?: return
        address.visibility = if (position == NET_ITEM) View.VISIBLE else View.GONE
        if (position == NET_ITEM) {
            if (address.text.isNotBlank()) service.connect(Link.NET, 0, address.text.toString())
        } else if (position != currentItem(service)) {
            service.connect(Link.LAN, position + 1, "")
        }
    }

    private fun onMemberTap(position: Int) {
        val service = PttService.instance ?: return
        val member = rows.getItem(position) ?: return
        if (member.id != service.myId) {
            service.toggleMute(member.id)
        }
    }

    private fun onTalkTouch(event: MotionEvent): Boolean {
        val service = PttService.instance ?: return false
        when (event.action) {
            MotionEvent.ACTION_DOWN -> service.startTalk()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> service.stopTalk()
        }
        return true
    }
    // endregion input

    /** One member row: a green dot while talking, grey otherwise, red and marked when muted. */
    private inner class MemberAdapter : ArrayAdapter<Member>(this@MainActivity, android.R.layout.simple_list_item_1) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = super.getView(position, convertView, parent) as TextView
            val member = getItem(position) ?: return view
            val dot = GradientDrawable()
            dot.shape = GradientDrawable.OVAL
            val muted = PttService.instance?.isMuted(member.id) == true
            dot.setColor(when {
                muted -> Color.rgb(200, 40, 40)
                member.isTalking(System.currentTimeMillis()) -> Color.rgb(40, 200, 60)
                else -> Color.GRAY
            })
            dot.setSize(36, 36)
            view.text = if (muted) member.name + "  (muted)" else member.name
            view.gravity = Gravity.CENTER_VERTICAL
            view.compoundDrawablePadding = 24
            view.setCompoundDrawablesWithIntrinsicBounds(dot, null, null, null)
            return view
        }
    }
}
