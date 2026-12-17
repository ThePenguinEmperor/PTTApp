package com.penguin.ptt

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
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
        private const val WIFI_CHANNELS = 1
        private const val LEVEL_MS = 80L
        private const val RING_DP = 18
        private val BACKGROUND = Color.rgb(16, 20, 24)
        private val CARD = Color.rgb(28, 34, 40)
        private val MUTED = Color.rgb(140, 150, 160)
        private val ACCENT = Color.rgb(79, 195, 247)
        private val IDLE = Color.rgb(38, 120, 90)
        private val LIVE = Color.rgb(211, 47, 47)
    }

    private lateinit var picker: Spinner
    private lateinit var info: TextView
    private lateinit var status: TextView
    private val retryWatch = Runnable { watch() }
    private var open = false
    private var inside = false
    private var updateDialog: AlertDialog? = null
    private var shownMembers = ""
    private lateinit var inviteButton: Button
    private lateinit var leaveButton: Button
    private lateinit var renameButton: Button
    private lateinit var powerButton: Button
    private lateinit var callButton: Button
    private lateinit var silentButton: Button
    private val redrawTalk = Runnable { showTalk() }
    private lateinit var body: LinearLayout
    private lateinit var talkButton: Button
    private lateinit var rows: ArrayAdapter<Member>
    private var saved: List<Channel>? = null
    private var inviteDialog: AlertDialog? = null

    // region lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        UpdateJob.schedule(this)
        offerSetup()
        onOpened(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        onOpened(intent)
    }

    /** A postponed update is offered again when the app is opened, but not on the way back from its other screens. */
    override fun onRestart() {
        super.onRestart()
        if (!inside) {
            Updater.postpone(this, 0L)
            offerSetup()
            return
        }
        inside = false
    }

    private fun offerSetup() {
        if (Setup.missing(this).isNotEmpty()) {
            openOwn(SetupActivity::class.java)
        }
    }

    private fun onOpened(from: Intent) {
        Updater.postpone(this, 0L)
        if (from.getBooleanExtra(Updater.INSTALL_NOW, false)) {
            from.removeExtra(Updater.INSTALL_NOW)
            install()
        }
    }

    private fun openOwn(screen: Class<*>) {
        inside = true
        startActivity(Intent(this, screen))
    }

    override fun onResume() {
        super.onResume()
        open = true
        saved = null
        PttService.start(this, true)
        watch()
        refresh()
        showUpdate()
        Updater(this).check(false) { runOnUiThread { showUpdate() } }
    }

    override fun onPause() {
        open = false
        talkButton.removeCallbacks(redrawTalk)
        PttService.instance?.watch(null)
        super.onPause()
    }

    private fun startService() {
        PttService.setOnline(this, true)
        PttService.start(this, true)
        watch()
    }

    /** Connects this screen to the service, trying again while it is still starting. */
    private fun watch() {
        val service = PttService.instance
        if (service != null) {
            if (open) service.watch { refresh() }
        } else if (open && PttService.isOnline(this)) {
            talkButton.removeCallbacks(retryWatch)
            talkButton.postDelayed(retryWatch, 200)
        }
    }
    // endregion lifecycle

    // region screen
    private fun buildScreen() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(20), dp(20), dp(20))
        root.setBackgroundColor(BACKGROUND)
        val title = TextView(this)
        title.text = "PTT"
        title.textSize = 26f
        title.setTextColor(Color.WHITE)
        title.typeface = Typeface.DEFAULT_BOLD
        powerButton = button("Disconnect") { onPower() }
        val header = LinearLayout(this)
        header.gravity = Gravity.CENTER_VERTICAL
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(button("Settings") { openOwn(SettingsActivity::class.java) })
        header.addView(powerButton)
        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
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
        inviteButton = button("Invite") { PttService.instance?.startInvite() }
        renameButton = button("Rename") { askRename() }
        leaveButton = button("Leave") { confirmLeave() }
        val actions = LinearLayout(this)
        actions.addView(inviteButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
        actions.addView(renameButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(leaveButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        status = TextView(this)
        status.setTextColor(Color.rgb(255, 183, 77))
        status.setPadding(dp(4), 0, dp(4), dp(8))
        val channelCard = card()
        channelCard.addView(picker)
        channelCard.addView(info)
        channelCard.addView(status)
        channelCard.addView(actions)
        val membersLabel = TextView(this)
        membersLabel.text = "MEMBERS"
        membersLabel.setTextColor(MUTED)
        membersLabel.textSize = 12f
        callButton = button("Call everyone") { PttService.instance?.call() }
        silentButton = button("Silent") { toggleSilent() }
        val membersHeader = LinearLayout(this)
        membersHeader.gravity = Gravity.CENTER_VERTICAL
        membersHeader.setPadding(dp(4), dp(6), 0, 0)
        membersHeader.addView(membersLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        membersHeader.addView(callButton)
        membersHeader.addView(silentButton)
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
        root.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        body.addView(channelCard)
        body.addView(membersHeader)
        body.addView(listCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        body.addView(talkButton, talkParams)
        root.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(Ui.page(this, root))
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
        val service = PttService.instance
        powerButton.text = if (service == null) "Connect" else "Disconnect"
        body.visibility = if (service == null) View.INVISIBLE else View.VISIBLE
        if (service == null) {
            return
        }
        val channels = service.channels()
        if (channels != saved) {
            saved = channels
            val items = listOf("WiFi - everyone here") + channels.map { "# " + it.name } + listOf("+ New channel")
            picker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        }
        if (picker.selectedItemPosition != currentItem(service)) {
            picker.setSelection(currentItem(service), false)
        }
        val inSaved = service.mode == Link.NET
        inviteButton.visibility = if (inSaved) View.VISIBLE else View.GONE
        leaveButton.visibility = inviteButton.visibility
        renameButton.visibility = inviteButton.visibility
        inviteButton.isEnabled = !service.isInviting()
        inviteButton.text = if (service.isInviting()) "Inviting..." else "Invite nearby"
        val keys = if (Option.SCREEN_KEYS.isOn(this)) "Press volume down, then up to talk." else "Double tap a volume key and hold to talk."
        info.text = (if (inSaved) "Private channel. Works on WiFi and mobile data. " else "Open to everyone on this WiFi. ") + keys
        callButton.isEnabled = service.canCall()
        callButton.setTextColor(if (service.canCall()) ACCENT else MUTED)
        silentButton.text = if (Option.SILENT.isOn(this)) "Silent: on" else "Silent: off"
        showTalk()
        val problem = service.status()
        status.text = problem
        status.visibility = if (problem.isEmpty()) View.INVISIBLE else View.VISIBLE
        showMembers(service)
        showInvite(service)
        showUpdate()
    }

    private fun showUpdate() {
        if (!open || updateDialog?.isShowing == true || !Updater.isDue(this)) {
            return
        }
        updateDialog = AlertDialog.Builder(this)
            .setTitle("A new PTT is ready")
            .setMessage("Build " + Updater.ready(this) + " is downloaded. Installing takes a few seconds, then open PTT again.")
            .setPositiveButton("Install") { _, _ -> install() }
            .setNegativeButton("Remind me later") { _, _ -> Updater.postpone(this, Updater.LATER_MS) }
            .setCancelable(false)
            .show()
    }

    /** When the install does not happen, the question comes back like after "later". */
    private fun install() {
        Updater.postpone(this, Updater.LATER_MS)
        Updater(this).installReady()
    }

    /** Draws the talk button; while talking its ring follows the microphone, so it redraws itself. */
    private fun showTalk() {
        val service = PttService.instance ?: return
        val circle = GradientDrawable()
        circle.shape = GradientDrawable.OVAL
        circle.setColor(if (service.talking) LIVE else IDLE)
        circle.setStroke(dp(RING_DP) * service.micLevel() / 100, Color.rgb(255, 171, 145))
        talkButton.background = circle
        talkButton.text = when {
            service.talking -> service.talkLabel()
            Option.TAP_TALK.isOn(this) -> "TAP\nTO TALK"
            else -> "HOLD\nTO TALK"
        }
        talkButton.removeCallbacks(redrawTalk)
        if (open && service.talking) {
            talkButton.postDelayed(redrawTalk, LEVEL_MS)
        }
    }

    private fun showMembers(service: PttService) {
        val now = System.currentTimeMillis()
        val list = service.members.list(now)
        val shown = list.joinToString("\n") { it.id.toString() + it.name + it.isTalking(now) + service.isMuted(it.id) }
        if (shown != shownMembers) {
            shownMembers = shown
            rows.clear()
            rows.addAll(list)
        }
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

    // endregion screen

    // region input
    private fun currentItem(service: PttService): Int {
        val index = saved.orEmpty().indexOfFirst { it.key == service.saved?.key }
        return if (service.mode == Link.NET && index >= 0) WIFI_CHANNELS + index else service.channel - 1
    }

    private fun onPick(position: Int) {
        val service = PttService.instance ?: return
        if (position == currentItem(service)) {
            return
        }
        when {
            position < WIFI_CHANNELS -> service.connect(Link.LAN, position + 1, null)
            position < WIFI_CHANNELS + saved.orEmpty().size -> service.connect(Link.NET, 0, saved.orEmpty()[position - WIFI_CHANNELS])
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

    private fun toggleSilent() {
        val silent = Option.SILENT.isOn(this)
        Option.SILENT.set(this, !silent)
        PttService.instance?.optionsChanged()
    }

    private fun onPower() {
        val service = PttService.instance
        if (service != null) {
            service.goOffline()
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startService()
        } else {
            openOwn(SetupActivity::class.java)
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
        if (Option.TAP_TALK.isOn(this)) {
            if (event.action == MotionEvent.ACTION_DOWN) service.toggleTalk()
            return true
        }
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
