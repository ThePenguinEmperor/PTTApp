package com.penguin.ptt

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView

/**
 * The only screen: channel picker, channel actions, member list and the push to talk button.
 * Built in code, no layouts.
 */
class MainActivity : Activity() {

    companion object {
        private const val WIFI_CHANNELS = 9
        private val BACKGROUND = Color.rgb(16, 20, 24)
        private val CARD = Color.rgb(28, 34, 40)
        private val MUTED = Color.rgb(140, 150, 160)
        private val ACCENT = Color.rgb(79, 195, 247)
        private val IDLE = Color.rgb(38, 120, 90)
        private val LIVE = Color.rgb(211, 47, 47)
    }

    private lateinit var picker: Spinner
    private lateinit var info: TextView
    private lateinit var keysButton: Button
    private lateinit var inviteButton: Button
    private lateinit var leaveButton: Button
    private lateinit var renameButton: Button
    private lateinit var lockBox: CheckBox
    private lateinit var talkButton: Button
    private lateinit var rows: ArrayAdapter<Member>
    private var saved: List<Channel> = emptyList()
    private var inviteDialog: AlertDialog? = null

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
        PttService.instance?.onChange = { refresh() }
        saved = emptyList()
        refresh()
    }

    override fun onPause() {
        PttService.instance?.onChange = null
        super.onPause()
    }

    private fun startService() {
        startForegroundService(Intent(this, PttService::class.java))
        talkButton.postDelayed({ onResume() }, 300)
    }
    // endregion lifecycle

    // region screen
    private fun buildScreen() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(20), dp(20), dp(20))
        root.setBackgroundColor(BACKGROUND)
        val title = TextView(this)
        title.text = "Push to talk"
        title.textSize = 26f
        title.setTextColor(Color.WHITE)
        title.typeface = Typeface.DEFAULT_BOLD
        picker = Spinner(this)
        picker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                onPick(position)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        info = TextView(this)
        info.setTextColor(MUTED)
        info.setPadding(dp(4), 0, dp(4), dp(8))
        keysButton = button("Enable volume keys") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        inviteButton = button("Invite") { PttService.instance?.startInvite() }
        renameButton = button("Rename") { askRename() }
        leaveButton = button("Leave") { confirmLeave() }
        val actions = LinearLayout(this)
        actions.addView(inviteButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
        actions.addView(renameButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(leaveButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val channelCard = card()
        channelCard.addView(picker)
        channelCard.addView(info)
        channelCard.addView(actions)
        lockBox = CheckBox(this)
        lockBox.text = "Talk button on lock screen"
        lockBox.setTextColor(MUTED)
        lockBox.setOnClickListener { PttService.instance?.onLockScreen = lockBox.isChecked }
        val membersLabel = TextView(this)
        membersLabel.text = "MEMBERS"
        membersLabel.setTextColor(MUTED)
        membersLabel.textSize = 12f
        membersLabel.setPadding(dp(4), dp(16), 0, dp(6))
        rows = MemberAdapter()
        val list = ListView(this)
        list.adapter = rows
        list.divider = null
        list.setOnItemClickListener { _, _, position, _ -> onMemberTap(position) }
        val listCard = card()
        listCard.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        talkButton = Button(this)
        talkButton.textSize = 20f
        talkButton.typeface = Typeface.DEFAULT_BOLD
        talkButton.setTextColor(Color.WHITE)
        talkButton.stateListAnimator = null
        talkButton.setOnTouchListener { _, event -> onTalkTouch(event) }
        val talkParams = LinearLayout.LayoutParams(dp(200), dp(200))
        talkParams.gravity = Gravity.CENTER_HORIZONTAL
        talkParams.topMargin = dp(20)
        root.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(16) })
        root.addView(channelCard)
        root.addView(keysButton)
        root.addView(lockBox)
        root.addView(membersLabel)
        root.addView(listCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(talkButton, talkParams)
        setContentView(root)
    }

    private fun card(): LinearLayout {
        val made = LinearLayout(this)
        made.orientation = LinearLayout.VERTICAL
        made.setPadding(dp(12), dp(8), dp(12), dp(8))
        made.background = rounded(CARD, dp(16).toFloat())
        return made
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable {
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.cornerRadius = radius
        return shape
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun button(label: String, action: () -> Unit): Button {
        val made = Button(this, null, android.R.attr.borderlessButtonStyle)
        made.text = label
        made.setTextColor(ACCENT)
        made.setOnClickListener { action() }
        return made
    }

    private fun refresh() {
        keysButton.visibility = if (keysEnabled()) View.GONE else View.VISIBLE
        val service = PttService.instance ?: return
        val channels = service.channels()
        if (channels != saved) {
            saved = channels
            val items = (1..WIFI_CHANNELS).map { "WiFi channel $it" } + channels.map { "# " + it.name } + listOf("+ New channel")
            picker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        }
        if (picker.selectedItemPosition != currentItem(service)) {
            picker.setSelection(currentItem(service), false)
        }
        lockBox.isChecked = service.onLockScreen
        val inSaved = service.mode == Link.NET
        inviteButton.visibility = if (inSaved) View.VISIBLE else View.GONE
        leaveButton.visibility = inviteButton.visibility
        renameButton.visibility = inviteButton.visibility
        inviteButton.isEnabled = !service.isInviting()
        inviteButton.text = if (service.isInviting()) "Inviting..." else "Invite nearby"
        info.text = if (inSaved) "Private channel. Works on WiFi and mobile data." else "Open to everyone on this WiFi. Vol-down tap, then hold vol-up to talk."
        val circle = GradientDrawable()
        circle.shape = GradientDrawable.OVAL
        circle.setColor(if (service.talking) LIVE else IDLE)
        talkButton.background = circle
        talkButton.text = if (service.talking) "TALKING" else "HOLD\nTO TALK"
        rows.clear()
        rows.addAll(service.members.list(System.currentTimeMillis()))
        showInvite(service)
    }

    private fun showInvite(service: PttService) {
        val offered = service.invite
        if (offered == null || inviteDialog?.isShowing == true) {
            return
        }
        inviteDialog = AlertDialog.Builder(this)
            .setTitle("Join channel " + offered.name + "?")
            .setMessage(service.inviteFrom + " invites you. You can then use it anytime, anywhere.")
            .setPositiveButton("Join") { _, _ -> service.answerInvite(true) }
            .setNegativeButton("No") { _, _ -> service.answerInvite(false) }
            .setCancelable(false)
            .show()
    }

    private fun keysEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabled.contains(packageName + "/")
    }
    // endregion screen

    // region input
    private fun currentItem(service: PttService): Int {
        val index = saved.indexOfFirst { it.key == service.saved?.key }
        return if (service.mode == Link.NET && index >= 0) WIFI_CHANNELS + index else service.channel - 1
    }

    private fun onPick(position: Int) {
        val service = PttService.instance ?: return
        if (position == currentItem(service)) {
            return
        }
        when {
            position < WIFI_CHANNELS -> service.connect(Link.LAN, position + 1, null)
            position < WIFI_CHANNELS + saved.size -> service.connect(Link.NET, 0, saved[position - WIFI_CHANNELS])
            else -> askNewChannel(service)
        }
    }

    private fun askNewChannel(service: PttService) {
        val name = EditText(this)
        name.hint = "Channel name"
        name.isSingleLine = true
        AlertDialog.Builder(this)
            .setTitle("New channel")
            .setMessage("Then invite people on the same WiFi. Only invited people can join.")
            .setView(name)
            .setPositiveButton("Create") { _, _ -> if (name.text.isNotBlank()) service.create(name.text.toString()) else refresh() }
            .setNegativeButton("Cancel") { _, _ -> refresh() }
            .show()
    }

    private fun askRename() {
        val service = PttService.instance ?: return
        val name = EditText(this)
        name.setText(service.saved?.name ?: "")
        name.isSingleLine = true
        AlertDialog.Builder(this)
            .setTitle("Rename channel")
            .setMessage("The new name is shown only on this phone.")
            .setView(name)
            .setPositiveButton("Save") { _, _ -> service.rename(name.text.toString()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmLeave() {
        val service = PttService.instance ?: return
        AlertDialog.Builder(this)
            .setTitle("Leave " + (service.saved?.name ?: "") + "?")
            .setMessage("You will need a new invite to join again.")
            .setPositiveButton("Leave") { _, _ -> service.leave() }
            .setNegativeButton("Cancel", null)
            .show()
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
            val muted = PttService.instance?.isMuted(member.id) == true
            dot.shape = GradientDrawable.OVAL
            dot.setColor(when {
                muted -> LIVE
                member.isTalking(System.currentTimeMillis()) -> Color.rgb(76, 217, 100)
                else -> Color.rgb(70, 80, 90)
            })
            dot.setSize(36, 36)
            view.text = if (muted) member.name + "  (muted)" else member.name
            view.setTextColor(if (muted) MUTED else Color.WHITE)
            view.gravity = Gravity.CENTER_VERTICAL
            view.compoundDrawablePadding = 24
            view.setCompoundDrawablesWithIntrinsicBounds(dot, null, null, null)
            return view
        }
    }
}
