package com.penguin.ptt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
 * Internet channels send a hello only every 25 s, to keep NAT open with little data.
 * Nothing is saved; a restart starts clean on channel 1.
 */
class PttService : Service() {

    companion object {
        const val TICK_MS = 1000L
        const val NET_HELLO_MS = 25000L
        const val LAN_TIMEOUT_MS = 6000L
        const val NET_TIMEOUT_MS = 60000L
        private const val NOTE_ID = 1
        private const val NOTE_CHANNEL = "ptt"

        /** The running service, or null. */
        @Volatile var instance: PttService? = null
    }

    val members = Members()
    val myId = Random.nextInt()
    var mode = Link.LAN
        private set
    var channel = 1
        private set
    var netName = ""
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
    private var rendezvous: Rendezvous? = null
    private var lastHello = 0L
    private val muted = HashSet<Int>()

    // region lifecycle
    override fun onCreate() {
        super.onCreate()
        instance = this
        myName = Settings.Global.getString(contentResolver, "device_name") ?: Build.MODEL
        voice = Voice(this) { sendAudio(it) }
        locks = takeLocks()
        startInForeground()
        connect(Link.LAN, 1, "")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        disconnect()
        voice.close()
        releaseLocks()
        instance = null
        super.onDestroy()
    }
    // endregion lifecycle

    // region controls
    /**
     * Switches the channel.
     * @param newMode Link.LAN (WiFi channel 1 to 9) or Link.NET (internet channel by name).
     */
    fun connect(newMode: Int, newChannel: Int, newName: String) {
        disconnect()
        mode = newMode
        channel = newChannel
        netName = newName.trim()
        members.clear()
        synchronized(muted) { muted.clear() }
        members.timeoutMs = if (mode == Link.LAN) LAN_TIMEOUT_MS else NET_TIMEOUT_MS
        link = try {
            Link(mode, { onPacket(it) }, { announce() })
        } catch (e: SocketException) {
            Log.e("PttService", "link: " + e.message)
            null
        }
        if (mode == Link.NET) {
            rendezvous = Rendezvous(netName) { onAnnounce(it) }
            announce()
        }
        lastHello = 0L
        onTick()
    }

    /** Starts transmitting. */
    fun startTalk() {
        if (!talking) {
            talking = true
            voice.startTalk()
            changed()
        }
    }

    /** Stops transmitting. */
    fun stopTalk() {
        if (talking) {
            talking = false
            voice.stopTalk()
            changed()
        }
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
    }

    private fun onPacket(packet: Packet) {
        if (packet.sender == myId || packet.channel != channelByte()) {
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
        voice.cleanup()
        updateNotification()
        changed()
        main.removeCallbacks(tick)
        main.postDelayed(tick, TICK_MS)
    }

    private fun changed() {
        main.post { onChange?.invoke() }
    }
    // endregion traffic

    // region system
    private fun takeLocks(): List<Any> {
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        val multicast = wifi.createMulticastLock("ptt")
        val wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ptt")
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
        val where = when (mode) {
            Link.NET -> "Internet: $netName"
            else -> "WiFi channel $channel"
        }
        val count = members.list(System.currentTimeMillis()).size
        return Notification.Builder(this, NOTE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Push to talk")
            .setContentText("$where - $count online")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }
    // endregion system
}
