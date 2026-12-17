package com.penguin.ptt

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Foreground service that keeps the channel alive in the background: network link, voice and member table.
 * While idle it runs no timer and holds no lock; incoming packets wake the phone. Members are asked to answer
 * only while the screen is watched. Private channels keep NAT open every 25 s, only while a far member is there.
 * The WiFi channel uses the WiFi itself, or the PC app when the WiFi is out of reach, never both.
 * Only the last channel is saved, never people.
 */
class PttService : Service() {

    companion object {
        const val PROBE_MS = 15000L
        const val MEMBER_TIMEOUT_MS = 40000L
        const val ANSWER_MS = 5000L
        const val INVITE_MS = 60000L
        const val CALL_MS = 5000L
        const val FROM_APP = "from_app"
        private const val VOICE_HOLD_MS = 5000L
        private const val SWEEP_MS = 600000L
        private const val INVITE_SWEEP_MS = 20000L
        private const val STUN_MS = 300000L
        private const val FIND_MS = 60000L
        private const val PROBLEM_MS = 8000L
        private const val RING_MS = 3000L
        private const val RECONNECT_ID = 2
        private const val NOTE_ID = 1
        private const val NOTE_CHANNEL = "ptt"
        private const val LOCK_CHANNEL = "ptt_lock"

        /** True unless the user disconnected; kept as a setting. */
        fun isOnline(context: Context): Boolean {
            return context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getBoolean("online", true)
        }

        /** Stores the connect choice. */
        fun setOnline(context: Context, online: Boolean) {
            context.getSharedPreferences("ptt", Context.MODE_PRIVATE).edit().putBoolean("online", online).apply()
        }

        /** This phone's name shown to others: the saved name, else the system device name. */
        fun deviceName(context: Context): String {
            val saved = context.getSharedPreferences("ptt", Context.MODE_PRIVATE).getString("name", "") ?: ""
            return saved.ifBlank { Settings.Global.getString(context.contentResolver, "device_name") ?: Build.MODEL }
        }

        /** Saves this phone's name; blank returns to the system device name. */
        fun setDeviceName(context: Context, name: String) {
            context.getSharedPreferences("ptt", Context.MODE_PRIVATE).edit().putString("name", name.trim().replace('|', ' ')).apply()
        }

        /** Starts the service, unless the user disconnected or the microphone is not allowed. */
        fun start(context: Context, fromApp: Boolean) {
            val allowed = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (allowed && isOnline(context)) {
                context.startForegroundService(Intent(context, PttService::class.java).putExtra(FROM_APP, fromApp))
            }
        }

        /** Asks the user to open the app, for when Android does not let it restart by itself. */
        fun askReconnect(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(NOTE_CHANNEL, "Push to talk", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            manager.notify(RECONNECT_ID, Notification.Builder(context, NOTE_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("PTT is off")
                .setContentText("Tap to connect again")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
        }

        /** The running service, or null. */
        @Volatile var instance: PttService? = null
    }

    val members = Members()
    val myId = Random.nextInt()
    var mode = Link.LAN
        private set
    var channel = 1
        private set
    var saved: Channel? = null
        private set
    var invite: Channel? = null
        private set
    var inviteFrom = ""
        private set
    @Volatile var talking = false
        private set

    private var onChange: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private val tick = Runnable { onTick() }
    private lateinit var myName: String
    private lateinit var voice: Voice
    private lateinit var power: Power
    private val talkLimit = Runnable { onTalkLimit() }
    private val talkWarning = Runnable { onTalkWarning() }
    private var limited = false
    private var talkStart = 0L
    private var lastCall = 0L
    private var lastRing = 0L
    @Volatile private var link: Link? = null
    private var network: NetworkWatch? = null
    private var keys: VolumeKeys? = null
    private var silentKeys: SilentKeys? = null
    @Volatile private var rendezvous: Rendezvous? = null
    private var micReady = false
    @Volatile private var lastVoice = 0L
    private var lastProbe = 0L
    private var lastSweep = 0L
    private var lastFind = 0L
    private var lastKeep = 0L
    private var lastStun = 0L
    private var problem = ""
    private var problemUntil = 0L
    private var shownText = ""
    private var lanBlocked = false
    private var tunnel: Tunnel? = null
    @Volatile var bypass: Network? = null
        private set
    private val muted = HashSet<Int>()
    private val outbox = Outbox()
    /** Members whose app numbers its voice frames. */
    private val modern = ConcurrentHashMap.newKeySet<Int>()
    private val greeted = ConcurrentHashMap.newKeySet<Int>()
    private var inviteUntil = 0L

    // region lifecycle
    override fun onCreate() {
        super.onCreate()
        instance = this
        myName = deviceName(this)
        voice = Voice(this, { sendAudio(it) }, { sendEnd() }, { main.post { onMicFail() } }, { talker, numbers -> askAgain(talker, numbers) })
        power = Power(this)
        makeNoteChannels()
        chooseKeys()
        network = NetworkWatch(this) { onNetworkChanged() }
        val last = getSharedPreferences("ptt", MODE_PRIVATE).getString("last_channel", "")
        val known = channels().firstOrNull { it.key == last }
        if (known != null) connect(Link.NET, 0, known) else connect(Link.LAN, 1, null)
    }

    /** Android lets the microphone work only after a start from the open app, so micReady follows that. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        micReady = micReady || Build.VERSION.SDK_INT < 30 || intent?.getBooleanExtra(FROM_APP, false) == true
        try {
            startInForeground()
        } catch (e: RuntimeException) {
            Log.e("PttService", "foreground: " + e.message)
            getSystemService(NotificationManager::class.java).cancel(NOTE_ID)
            askReconnect(this)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        main.removeCallbacks(talkLimit)
        main.removeCallbacks(talkWarning)
        keys?.close()
        silentKeys?.close()
        network?.close()
        disconnect()
        voice.close()
        power.close()
        instance = null
        onChange?.invoke()
        PttWidget.update(this)
        super.onDestroy()
    }
    // endregion lifecycle

    // region controls
    /**
     * Switches the channel.
     * @param newMode Link.LAN (open WiFi channel, from newChannel) or Link.NET (newSaved, peer to peer).
     */
    fun connect(newMode: Int, newChannel: Int, newSaved: Channel?) {
        disconnect()
        mode = newMode
        channel = newChannel
        saved = newSaved
        inviteUntil = 0L
        members.clear()
        synchronized(muted) { muted.clear() }
        getSharedPreferences("ptt", MODE_PRIVATE).edit().putString("last_channel", newSaved?.key ?: "").apply()
        openLink()
        if (mode == Link.NET && newSaved != null) {
            rendezvous = Rendezvous(newSaved.key) { onAnnounce(it) }
            announce()
        }
        lastStun = System.currentTimeMillis()
        findMembers()
        onTick()
    }

    /**
     * Connects or disconnects the app screen; members are asked to answer only while it is connected.
     * @param callback called on the main thread whenever the screen should refresh, or null when it closes.
     */
    fun watch(callback: (() -> Unit)?) {
        val opened = callback != null && onChange == null
        onChange = callback
        val now = System.currentTimeMillis()
        members.timeoutMs = if (callback != null) MEMBER_TIMEOUT_MS else Long.MAX_VALUE / 2
        if (opened) {
            tunnel?.retry()
            members.grace(now, ANSWER_MS)
            lastProbe = 0L
            if (mode == Link.NET && link?.hasFarPeers() != true) announce()
            if (mode == Link.LAN && now - lastSweep > SWEEP_MS) findMembers()
        }
        onTick()
    }

    /** Starts transmitting, or shows why it cannot. */
    fun startTalk() {
        if (talking) {
            return
        }
        val reason = when {
            voice.isBusy() -> "Not while a call is on"
            !micReady -> "Open PTT once to talk"
            tunnel?.isUp() == false -> "No WiFi, and the PC was not found"
            !voice.startTalk() -> "The microphone is not available"
            else -> ""
        }
        if (reason.isNotEmpty()) {
            fail(reason)
            return
        }
        talking = true
        voice.drop(myId)
        lastVoice = System.currentTimeMillis()
        beep(ToneGenerator.TONE_PROP_BEEP)
        vibrate(longArrayOf(0, 35))
        talkStart = lastVoice
        limited = Option.TALK_LIMIT.isOn(this)
        if (limited) {
            main.postDelayed(talkWarning, TalkClock.LIMIT_MS - TalkClock.WARN_MS)
            main.postDelayed(talkLimit, TalkClock.LIMIT_MS)
        }
        if (mode == Link.NET && members.list(lastVoice).size < 2) announce()
        onTick()
    }

    /** True while anyone talks or did so seconds ago. */
    fun isVoiceActive(): Boolean {
        val silence = System.currentTimeMillis() - lastVoice
        return talking || silence < VOICE_HOLD_MS
    }

    /** What the user should know now: a problem, no network, or an empty string. */
    fun status(): String {
        return when {
            System.currentTimeMillis() < problemUntil -> problem
            link == null -> "The network port is in use by another app"
            tunnel?.isUp() != false -> ""
            lanBlocked -> "A VPN blocks the WiFi channel, and the PC app was not found. Open PTT on the PC, or turn the VPN off."
            mode == Link.LAN -> "No WiFi, and the PC app was not found. Join a WiFi network or pick a private channel."
            else -> ""
        }
    }

    /** Starts or stops transmitting, for the widget and the lock screen. */
    fun toggleTalk() {
        if (talking) stopTalk() else startTalk()
    }

    /** Picks up a new device name and tells the channel at once. */
    fun nameChanged() {
        val name = deviceName(this)
        if (name != myName) {
            myName = name
            members.remove(myId)
            link?.send(hello())
            link?.send(version())
            announce()
            onTick()
        }
    }

    /** Leaves the channel and stops the service until the user connects again from the app. */
    fun goOffline() {
        setOnline(this, false)
        stopTalk()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Short name of where this phone is talking now. */
    fun channelLabel(): String {
        return when {
            mode == Link.NET -> saved?.name ?: ""
            tunnel != null -> "WiFi through the PC"
            else -> "WiFi"
        }
    }

    /** Plays your own message back after you talked, kept as a setting. */
    var hearSelf: Boolean
        get() = getSharedPreferences("ptt", MODE_PRIVATE).getBoolean("hear_self", false)
        set(value) {
            getSharedPreferences("ptt", MODE_PRIVATE).edit().putBoolean("hear_self", value).apply()
        }

    /** Keeps CPU and WiFi awake all the time, kept as a setting; for phones that miss calls while asleep. */
    var alwaysReady: Boolean
        get() = getSharedPreferences("ptt", MODE_PRIVATE).getBoolean("always_ready", false)
        set(value) {
            getSharedPreferences("ptt", MODE_PRIVATE).edit().putBoolean("always_ready", value).apply()
            onTick()
        }

    /** Optional talk button on the lock screen, kept as a setting. */
    var onLockScreen: Boolean
        get() = getSharedPreferences("ptt", MODE_PRIVATE).getBoolean("lock_screen", false)
        set(value) {
            getSharedPreferences("ptt", MODE_PRIVATE).edit().putBoolean("lock_screen", value).apply()
            updateNotification()
        }

    /** Stops transmitting. */
    fun stopTalk() {
        if (talking) {
            talking = false
            lastVoice = System.currentTimeMillis()
            main.removeCallbacks(talkLimit)
            main.removeCallbacks(talkWarning)
            voice.stopTalk()
            beep(ToneGenerator.TONE_PROP_ACK)
            changed()
        }
    }

    /** What the talk button shows while talking. */
    fun talkLabel(): String {
        val talked = System.currentTimeMillis() - talkStart
        return TalkClock.label(talked, limited)
    }

    /** Microphone loudness now, 0 to 100. */
    fun micLevel(): Int {
        return if (talking) voice.level else 0
    }

    /** True when everyone can be called; not again within CALL_MS. */
    fun canCall(): Boolean {
        val passed = System.currentTimeMillis() - lastCall
        return passed >= CALL_MS
    }

    /** Rings everyone on the channel. */
    fun call() {
        if (!canCall()) {
            return
        }
        lastCall = System.currentTimeMillis()
        link?.send(Packet(Packet.CALL, channelByte(), myId, myName.toByteArray(Charsets.UTF_8)))
        beep(ToneGenerator.TONE_PROP_BEEP2)
        show("Calling everyone on this channel")
        main.postDelayed({ changed() }, CALL_MS + 100)
    }

    /** Applies a changed Option and shows it on the screen and in the notification. */
    fun optionsChanged() {
        chooseKeys()
        changed()
    }

    private fun chooseKeys() {
        val silent = Option.SCREEN_KEYS.isOn(this)
        if (silent && silentKeys == null) {
            keys?.close()
            keys = null
            silentKeys = SilentKeys(this, this)
        } else if (!silent && keys == null) {
            silentKeys?.close()
            silentKeys = null
            keys = VolumeKeys(this, this)
        }
    }

    private fun onTalkWarning() {
        beep(ToneGenerator.TONE_PROP_BEEP2)
        vibrate(longArrayOf(0, 40, 80, 40))
    }

    private fun onTalkLimit() {
        stopTalk()
        fail("Stopped after 2 minutes of talking")
    }

    private fun onMicFail() {
        stopTalk()
        fail("The microphone is blocked. Open PTT and try again.")
    }

    private fun fail(reason: String) {
        beep(ToneGenerator.TONE_PROP_NACK)
        vibrate(longArrayOf(0, 60, 80, 60))
        show(reason)
    }

    /** Shows a short message on the screen and in the notification for PROBLEM_MS. */
    private fun show(text: String) {
        problem = text
        problemUntil = System.currentTimeMillis() + PROBLEM_MS
        main.postDelayed({ changed() }, PROBLEM_MS + 100)
        changed()
    }

    /** Rings for a CALL; it may arrive twice, as a broadcast and directly. */
    private fun onCall(packet: Packet) {
        val now = System.currentTimeMillis()
        val name = String(packet.body, Charsets.UTF_8)
        members.seen(packet.sender, name, now)
        if (isMuted(packet.sender) || now - lastRing < RING_MS) {
            return
        }
        lastRing = now
        power.blink(RING_MS)
        main.post {
            show("$name is calling")
            vibrate(longArrayOf(0, 300, 200, 300, 200, 300))
            if (!Option.SILENT.isOn(this) && !voice.isBusy()) {
                for (step in 0..2) main.postDelayed({ beep(ToneGenerator.TONE_PROP_BEEP2) }, step * 500L)
            }
        }
    }

    /** Saved channels, kept on the phone until left. */
    fun channels(): List<Channel> {
        val stored = getSharedPreferences("ptt", MODE_PRIVATE).getStringSet("channels", emptySet()) ?: emptySet()
        return stored.mapNotNull { Channel.decode(it) }.sortedBy { it.name.lowercase() }
    }

    /** Creates a channel, saves it and joins it. */
    fun create(name: String) {
        val made = Channel.create(name)
        save(channels() + made)
        connect(Link.NET, 0, made)
    }

    /** Forgets the current saved channel and returns to WiFi channel 1. */
    fun leave() {
        val current = saved ?: return
        save(channels().filter { it.key != current.key })
        connect(Link.LAN, 1, null)
    }

    /** Renames the current saved channel on this phone only. */
    fun rename(newName: String) {
        val current = saved ?: return
        val renamed = Channel(current.key, newName.trim().replace('|', ' '))
        if (renamed.name.isEmpty()) {
            return
        }
        save(channels().filter { it.key != current.key } + renamed)
        saved = renamed
        changed()
    }

    /** Sends an invite to the current saved channel on the local network for INVITE_MS. */
    fun startInvite() {
        inviteUntil = System.currentTimeMillis() + INVITE_MS
        lastSweep = 0L
        onTick()
    }

    /** True while invites are being broadcast. */
    fun isInviting(): Boolean {
        return System.currentTimeMillis() < inviteUntil
    }

    /** Answers the pending invite; accepting saves and joins the channel. */
    fun answerInvite(accept: Boolean) {
        val offered = invite ?: return
        invite = null
        if (accept) {
            save(channels().filter { it.key != offered.key } + offered)
            connect(Link.NET, 0, offered)
        }
        changed()
    }

    private fun save(list: List<Channel>) {
        getSharedPreferences("ptt", MODE_PRIVATE).edit().putStringSet("channels", list.map { it.encode() }.toSet()).apply()
    }

    private fun onInvite(packet: Packet) {
        val parts = String(packet.body, Charsets.UTF_8).split('|', limit = 3)
        val offered = if (parts.size == 3) Channel.decode(parts[0] + "|" + parts[1]) else null
        if (offered == null || invite != null || channels().any { it.key == offered.key }) {
            return
        }
        invite = offered
        inviteFrom = parts[2]
        changed()
    }

    /** Mutes or unmutes a member's audio on this phone, for this session only. */
    fun toggleMute(id: Int) {
        synchronized(muted) {
            if (!muted.remove(id)) muted.add(id)
        }
        changed()
    }

    /** True when this phone does not play the member's audio. */
    fun isMuted(id: Int): Boolean {
        return synchronized(muted) { id in muted }
    }

    private fun disconnect() {
        link?.send(Packet(Packet.BYE, channelByte(), myId))
        link?.close()
        link = null
        greeted.clear()
        tunnel?.close()
        tunnel = null
        lastSweep = 0L
        rendezvous?.close()
        rendezvous = null
    }
    // endregion controls

    // region traffic
    private fun vibrate(pattern: LongArray) {
        @Suppress("DEPRECATION")
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }

    /** Opens UDP on the best way out: the WiFi past a VPN when that is allowed, else the phone's normal route. */
    private fun openLink() {
        bypass = network?.bypass()
        link = try {
            Link(mode, myId, bypass, { onPacket(it) }, { announce() })
        } catch (e: IOException) {
            Log.e("PttService", "link: " + e.message)
            null
        }
        chooseWay()
    }

    /** Uses the PC for the WiFi channel only while the WiFi itself is out of reach. */
    private fun chooseWay() {
        lanBlocked = bypass == null && network?.isLanBlocked() == true
        val needed = mode == Link.LAN && link != null && (lanBlocked || link?.hasLan() != true)
        if (!needed) {
            tunnel?.close()
            tunnel = null
        } else if (tunnel == null) {
            tunnel = Tunnel({ Updater.pcHosts(this) }, { network?.proxy() }, { onPacket(it) }, { main.post { onTunnel() } })
        } else {
            tunnel?.retry()
        }
        link?.tunnel = tunnel
    }

    /** Someone new asks who is here: perhaps the PC that was missing. Asked at most every FIND_MS. */
    private fun findPc() {
        val now = System.currentTimeMillis()
        if (tunnel?.isUp() == false && now - lastFind >= FIND_MS) {
            lastFind = now
            power.blink(Power.SWEEP_MS)
            tunnel?.retry()
        }
    }

    private fun onTunnel() {
        members.clear()
        if (tunnel?.isUp() == true) {
            link?.send(probe())
            link?.send(version())
        }
        onTick()
    }

    private fun onNetworkChanged() {
        val current = link ?: return
        val blocked = lanBlocked
        val moved = current.addressesChanged()
        val rebind = network?.bypass() != bypass
        if (rebind) {
            current.close()
            openLink()
        } else {
            chooseWay()
        }
        if (!rebind && !moved && blocked == lanBlocked) {
            return
        }
        members.clear()
        link?.forgetLan()
        rendezvous?.reconnect()
        lastStun = System.currentTimeMillis()
        announce()
        findMembers()
        onTick()
    }

    /** Asks the whole network once who is here; this also introduces this phone to sleeping ones. */
    private fun findMembers() {
        val ask = probe()
        link?.send(ask)
        link?.send(version())
        if (mode == Link.LAN) {
            lastSweep = System.currentTimeMillis()
            power.blink(Power.SWEEP_MS)
            link?.sweep(ask)
        }
    }

    private fun beep(tone: Int) {
        try {
            val generator = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
            generator.startTone(tone, 120)
            main.postDelayed({ generator.release() }, 300)
        } catch (e: RuntimeException) {
            Log.e("PttService", "beep: " + e.message)
        }
    }

    private fun channelByte(): Int {
        return if (mode == Link.LAN) channel else 0
    }

    private fun hello(): Packet {
        return Packet(Packet.HELLO, channelByte(), myId, myName.toByteArray(Charsets.UTF_8))
    }

    private fun probe(): Packet {
        return Packet(Packet.PROBE, channelByte(), myId, myName.toByteArray(Charsets.UTF_8))
    }

    private fun version(): Packet {
        return Packet(Packet.VERSION, channelByte(), myId, VoiceFrame.version(Updater.currentBuild(this).toInt(), Updater.newest(this).toInt()))
    }

    /** Tells everyone on the channel about a newer build this phone found. */
    fun tellVersion() {
        link?.send(version())
        changed()
    }

    private fun announce() {
        val current = link ?: return
        rendezvous?.publish("$myId|${current.candidates()}|$myName")
    }

    private fun onAnnounce(text: String) {
        val parts = text.split('|', limit = 3)
        val id = parts[0].toIntOrNull()
        if (parts.size < 3 || id == null || id == myId) {
            return
        }
        val now = System.currentTimeMillis()
        val isNew = members.list(now).none { it.id == id }
        members.seen(id, parts[2], now)
        link?.addPeer(id, parts[1], hello())
        if (isNew) {
            link?.refresh()
            announce()
        }
        main.post { onTick() }
    }

    /** Sends numbered voice; older apps on the channel also get the voice they know. */
    private fun sendAudio(pcm: ByteArray) {
        lastVoice = System.currentTimeMillis()
        members.heard(myId, lastVoice)
        val body = outbox.add(Ulaw.encode(pcm))
        link?.send(Packet(Packet.VOICE, channelByte(), myId, body))
        val others = members.list(lastVoice).map { it.id } - myId
        if (others.isEmpty() || !modern.containsAll(others)) {
            link?.send(Packet(Packet.AUDIO, channelByte(), myId, Ulaw.encode(Sound.halve(pcm))))
        }
        hearMyself(body)
    }

    /** Sent twice, since nobody can ask for a lost end. */
    private fun sendEnd() {
        val end = outbox.finish() ?: return
        repeat(2) { link?.send(Packet(Packet.VOICE, channelByte(), myId, end)) }
        hearMyself(end)
    }

    /** Played after talking: the echo canceller would cut up a voice that plays while the microphone is on. */
    private fun hearMyself(body: ByteArray) {
        val frame = VoiceFrame.readVoice(body)
        if (hearSelf && frame != null) {
            voice.receive(myId, frame, true)
        }
    }

    private fun askAgain(talker: Int, numbers: List<Int>) {
        if (talker in modern) {
            link?.reply(talker, Packet(Packet.RESEND, channelByte(), myId, VoiceFrame.resend(talker, numbers)))
        }
    }

    private fun onVoice(packet: Packet, now: Long) {
        val frame = VoiceFrame.readVoice(packet.body) ?: return
        modern.add(packet.sender)
        if (frame.sound != null) {
            onHeard(packet.sender, now)
        }
        if (isPlayed(packet.sender)) {
            voice.receive(packet.sender, frame)
        }
    }

    private fun onAudio(packet: Packet, now: Long) {
        if (packet.sender in modern) {
            return
        }
        onHeard(packet.sender, now)
        if (isPlayed(packet.sender)) {
            voice.play(packet.sender, Sound.double(Ulaw.decode(packet.body)))
        }
    }

    private fun isPlayed(id: Int): Boolean {
        return !isMuted(id) && !Option.SILENT.isOn(this)
    }

    /** Wakes the phone for a message and shows who talks. */
    private fun onHeard(sender: Int, now: Long) {
        val quiet = now - lastVoice > VOICE_HOLD_MS
        val wasTalking = members.talker(now, myId) != null
        lastVoice = now
        if (quiet) {
            power.apply(Cadence.need(onChange != null, true, false, alwaysReady))
            main.post { onTick() }
        }
        members.heard(sender, now)
        if (quiet && !isMuted(sender) && Option.VIBRATE.isOn(this)) {
            vibrate(longArrayOf(0, 60))
        }
        if (!wasTalking) {
            changed()
        }
    }

    private fun onVersion(packet: Packet) {
        modern.add(packet.sender)
        Updater(this).onHint(VoiceFrame.readNewest(packet.body).toLong())
    }

    private fun onPacket(packet: Packet) {
        power.blink(Power.ANSWER_MS)
        if (packet.type == Packet.INVITE) {
            main.post { onInvite(packet) }
            return
        }
        if (packet.channel != channelByte()) {
            return
        }
        val now = System.currentTimeMillis()
        when (packet.type) {
            Packet.HELLO -> {
                members.seen(packet.sender, String(packet.body, Charsets.UTF_8), now)
                if (greeted.add(packet.sender)) {
                    link?.reply(packet.sender, version())
                }
            }
            Packet.PROBE -> {
                members.seen(packet.sender, String(packet.body, Charsets.UTF_8), now)
                link?.reply(packet.sender, hello())
                link?.reply(packet.sender, version())
                findPc()
            }
            Packet.AUDIO -> onAudio(packet, now)
            Packet.CALL -> onCall(packet)
            Packet.VERSION -> onVersion(packet)
            Packet.VOICE -> onVoice(packet, now)
            Packet.RESEND -> outbox.again(VoiceFrame.readResend(packet.body, myId)).forEach {
                link?.reply(packet.sender, Packet(Packet.VOICE, channelByte(), myId, it))
            }
            Packet.BYE -> {
                members.remove(packet.sender)
                link?.removePeer(packet.sender)
                changed()
            }
        }
    }

    /** Does what is due now, takes or frees the locks, and runs again only while something needs it. */
    private fun onTick() {
        main.removeCallbacks(tick)
        val now = System.currentTimeMillis()
        val watched = onChange != null
        val busy = isVoiceActive() || isInviting()
        val far = mode == Link.NET && link?.hasFarPeers() == true
        members.seen(myId, "$myName (you)", now)
        if (watched && now - lastProbe >= PROBE_MS) {
            lastProbe = now
            link?.send(probe())
        }
        if (far && now - lastKeep >= Cadence.KEEPALIVE_MS) {
            lastKeep = now
            link?.keepAlive(hello())
        }
        if (far && now - lastStun >= STUN_MS) {
            lastStun = now
            link?.refresh()
        }
        sendInvite(now)
        if (busy && voice.isBusy()) {
            stopTalk()
        }
        voice.cleanup()
        power.apply(Cadence.need(watched, busy, far, alwaysReady))
        changed()
        val delay = Cadence.delay(watched, busy, far)
        if (delay != Cadence.NONE) {
            main.postDelayed(tick, delay)
        }
    }

    private fun sendInvite(now: Long) {
        val current = saved
        if (current == null || !isInviting()) {
            return
        }
        val packet = Packet(Packet.INVITE, 0, myId, (current.encode() + "|" + myName).toByteArray(Charsets.UTF_8))
        link?.broadcast(packet)
        if (now - lastSweep >= INVITE_SWEEP_MS) {
            lastSweep = now
            link?.sweep(packet)
        }
    }

    private fun changed() {
        main.post {
            if (instance == this) {
                updateNotification()
                onChange?.invoke()
            }
        }
    }
    // endregion traffic

    // region system
    private fun makeNoteChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(NOTE_CHANNEL, "Push to talk", NotificationManager.IMPORTANCE_LOW))
        val lock = NotificationChannel(LOCK_CHANNEL, "Push to talk on lock screen", NotificationManager.IMPORTANCE_DEFAULT)
        lock.setSound(null, null)
        lock.enableVibration(false)
        lock.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        manager.createNotificationChannel(lock)
    }

    private fun startInForeground() {
        getSystemService(NotificationManager::class.java).cancel(RECONNECT_ID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTE_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTE_ID, buildNotification())
        }
    }

    /** Redraws the notification and the widget, only when what they show is different. */
    private fun updateNotification() {
        val shown = noteText() + talking + onLockScreen
        if (shown != shownText) {
            shownText = shown
            getSystemService(NotificationManager::class.java).notify(NOTE_ID, buildNotification())
            PttWidget.update(this)
        }
    }

    private fun noteText(): String {
        val offered = invite
        val talker = members.talker(System.currentTimeMillis(), myId)
        return when {
            offered != null -> "Invite to " + offered.name + " from " + inviteFrom + " - open to answer"
            status().isNotEmpty() -> status()
            talker != null -> channelLabel() + " - " + talker + " is talking"
            Option.SILENT.isOn(this) -> channelLabel() + " - silent"
            else -> channelLabel() + " - listening"
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, if (onLockScreen) LOCK_CHANNEL else NOTE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Push to talk")
            .setContentText(noteText())
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(if (onLockScreen) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE)
            .setActions(*(if (onLockScreen) arrayOf(talkAction(), offAction()) else arrayOf(offAction())))
            .build()
    }

    private fun offAction(): Notification.Action {
        val icon = Icon.createWithResource(this, android.R.drawable.ic_lock_power_off)
        return Notification.Action.Builder(icon, "Disconnect", PttWidget.actionIntent(this, PttWidget.DISCONNECT)).build()
    }

    private fun talkAction(): Notification.Action {
        val icon = Icon.createWithResource(this, android.R.drawable.ic_btn_speak_now)
        return Notification.Action.Builder(icon, if (talking) "Stop talking" else "Talk", PttWidget.actionIntent(this, PttWidget.TOGGLE)).build()
    }
    // endregion system
}
