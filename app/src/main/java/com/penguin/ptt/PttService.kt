package com.penguin.ptt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import java.net.SocketException
import kotlin.random.Random

/**
 * Foreground service that keeps the channel alive in the background:
 * network link, voice, member table and the hello timer.
 * Private channels send a hello only every 25 s, to keep NAT open with little data.
 * Nothing is saved; a restart starts clean on channel 1.
 */
class PttService : Service() {

    companion object {
        const val TICK_MS = 1000L
        const val NET_HELLO_MS = 25000L
        const val LAN_TIMEOUT_MS = 6000L
        const val NET_TIMEOUT_MS = 60000L
        const val INVITE_MS = 60000L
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
    var talking = false
        private set

    /** Called on the main thread whenever the screen should refresh. */
    var onChange: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val tick = Runnable { onTick() }
    private lateinit var myName: String
    private lateinit var voice: Voice
    private lateinit var locks: List<Any>
    private var link: Link? = null
    private var keys: VolumeKeys? = null
    private var rendezvous: Rendezvous? = null
    private var lastHello = 0L
    private val muted = HashSet<Int>()
    private var inviteUntil = 0L

    // region lifecycle
    override fun onCreate() {
        super.onCreate()
        instance = this
        myName = deviceName(this)
        voice = Voice(this) { sendAudio(it) }
        locks = takeLocks()
        startInForeground()
        keys = VolumeKeys(this, this)
        connect(Link.LAN, 1, null)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        keys?.close()
        disconnect()
        voice.close()
        releaseLocks()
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
        members.timeoutMs = if (mode == Link.LAN) LAN_TIMEOUT_MS else NET_TIMEOUT_MS
        link = try {
            Link(mode, { onPacket(it) }, { announce() })
        } catch (e: SocketException) {
            Log.e("PttService", "link: " + e.message)
            null
        }
        if (mode == Link.NET && newSaved != null) {
            rendezvous = Rendezvous(newSaved.key) { onAnnounce(it) }
            announce()
        }
        lastHello = 0L
        onTick()
    }

    /** Starts transmitting. */
    fun startTalk() {
        if (!talking) {
            talking = true
            beep(ToneGenerator.TONE_PROP_BEEP)
            voice.startTalk()
            changed()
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
            lastHello = 0L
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
        return if (mode == Link.NET) saved?.name ?: "" else "WiFi"
    }

    /** Plays your own voice back while talking, kept as a setting. */
    var hearSelf: Boolean
        get() = getSharedPreferences("ptt", MODE_PRIVATE).getBoolean("hear_self", false)
        set(value) {
            getSharedPreferences("ptt", MODE_PRIVATE).edit().putBoolean("hear_self", value).apply()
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
            voice.stopTalk()
            beep(ToneGenerator.TONE_PROP_ACK)
            changed()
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

    /** Broadcasts an invite to the current saved channel on the local network for INVITE_MS. */
    fun startInvite() {
        inviteUntil = System.currentTimeMillis() + INVITE_MS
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
        updateNotification()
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
        rendezvous?.close()
        rendezvous = null
    }
    // endregion controls

    // region traffic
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
            announce()
        }
        changed()
    }

    private fun sendAudio(frame: ByteArray) {
        members.heard(myId, System.currentTimeMillis())
        link?.send(Packet(Packet.AUDIO, channelByte(), myId, frame))
        if (hearSelf) {
            voice.play(myId, frame)
        }
    }

    private fun onPacket(packet: Packet) {
        if (packet.sender == myId) {
            return
        }
        if (packet.type == Packet.INVITE) {
            main.post { onInvite(packet) }
            return
        }
        if (packet.channel != channelByte()) {
            return
        }
        val now = System.currentTimeMillis()
        when (packet.type) {
            Packet.HELLO -> members.seen(packet.sender, String(packet.body, Charsets.UTF_8), now)
            Packet.AUDIO -> {
                val wasTalking = members.list(now).any { it.id == packet.sender && it.isTalking(now) }
                members.heard(packet.sender, now)
                if (!isMuted(packet.sender)) voice.play(packet.sender, packet.body)
                if (!wasTalking) changed()
            }
            Packet.BYE -> {
                members.remove(packet.sender)
                link?.removePeer(packet.sender)
                changed()
            }
        }
    }

    private fun onTick() {
        val now = System.currentTimeMillis()
        members.seen(myId, "$myName (you)", now)
        if (now - lastHello >= if (mode == Link.LAN) TICK_MS else NET_HELLO_MS) {
            lastHello = now
            link?.refresh()
            link?.send(hello())
        }
        val current = saved
        if (current != null && isInviting()) {
            link?.broadcast(Packet(Packet.INVITE, 0, myId, (current.encode() + "|" + myName).toByteArray(Charsets.UTF_8)))
        }
        voice.cleanup()
        updateNotification()
        changed()
        main.removeCallbacks(tick)
        main.postDelayed(tick, TICK_MS)
    }

    private fun changed() {
        main.post {
            if (onLockScreen) updateNotification()
            onChange?.invoke()
            PttWidget.update(this)
        }
    }
    // endregion traffic

    // region system
    private fun takeLocks(): List<Any> {
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        val multicast = wifi.createMulticastLock("ptt")
        val wifiLock = wifi.createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ptt")
        val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ptt:link")
        multicast.acquire()
        wifiLock.acquire()
        wake.acquire()
        return listOf(multicast, wifiLock, wake)
    }

    private fun releaseLocks() {
        locks.forEach {
            when (it) {
                is WifiManager.MulticastLock -> it.release()
                is WifiManager.WifiLock -> it.release()
                is PowerManager.WakeLock -> it.release()
            }
        }
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(NOTE_CHANNEL, "Push to talk", NotificationManager.IMPORTANCE_LOW))
        val lock = NotificationChannel(LOCK_CHANNEL, "Push to talk on lock screen", NotificationManager.IMPORTANCE_DEFAULT)
        lock.setSound(null, null)
        lock.enableVibration(false)
        lock.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        manager.createNotificationChannel(lock)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTE_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTE_ID, buildNotification())
        }
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTE_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val where = channelLabel()
        val count = members.list(System.currentTimeMillis()).size
        return Notification.Builder(this, if (onLockScreen) LOCK_CHANNEL else NOTE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Push to talk")
            .setContentText(invite?.let { "Invite to " + it.name + " from " + inviteFrom + " - open to answer" } ?: "$where - $count online")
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
