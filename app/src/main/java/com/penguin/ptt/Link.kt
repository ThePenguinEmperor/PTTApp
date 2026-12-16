package com.penguin.ptt

import android.net.Network
import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.SocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Serverless UDP transport.
 * LAN: HELLO and BYE are broadcast to every local subnet on PORT; audio goes unicast to each known member,
 * because WiFi delays broadcasts and a sleeping phone does not get them, and falls back to broadcast.
 * NET: direct peer to peer; each peer is reached at the candidate address it answers from.
 * Both modes listen on PORT, so LAN invites arrive in either mode. Packets from selfId are ignored.
 * While tunnel is set, the WiFi channel goes through it instead of UDP.
 * Sends run on worker threads, so callers may be on the main thread.
 * @param wifi the WiFi to use past another app's VPN, or null for the phone's normal route.
 */
class Link(private val mode: Int, private val selfId: Int, private val wifi: Network?,
           private val onPacket: (Packet) -> Unit, private val onPublic: (String) -> Unit) {

    companion object {
        const val LAN = 0
        const val NET = 1
        const val PORT = 40000
        private val DIRECT = setOf(Packet.AUDIO, Packet.VOICE)
        private const val TAG = "PttLink"
        private const val FAR_PEER_MS = 90000L

        private const val ERROR_PAUSE_MS = 500L

        private fun interfaces(): List<NetworkInterface> {
            return try {
                NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            } catch (e: IOException) {
                Log.e(TAG, "interfaces: " + e.message)
                emptyList()
            }
        }

        /** This phone's IPv4 addresses on local networks. */
        fun localIpv4(): List<InterfaceAddress> {
            val all = interfaces().flatMap { it.interfaceAddresses }
            return all.filter { it.address is Inet4Address && it.broadcast != null }
        }
    }

    private class Peer(val candidates: List<SocketAddress>, var confirmed: SocketAddress?, var lastSeen: Long) {

        /** True unless the peer answered from a local address. */
        fun isFar(): Boolean {
            val address = (confirmed as? InetSocketAddress)?.address
            return address == null || !Subnet.isNear(address)
        }
    }

    private val socket = DatagramSocket(null)
    private val worker = Executors.newSingleThreadExecutor()
    private val peers = HashMap<Int, Peer>()
    private val lanPeers = HashMap<Int, SocketAddress>()
    @Volatile private var broadcasts: List<SocketAddress> = emptyList()
    private var localAddresses = ""
    @Volatile private var running = true
    @Volatile var publicAddress = ""
        private set
    @Volatile var tunnel: Tunnel? = null

    init {
        socket.reuseAddress = true
        socket.broadcast = true
        socket.bind(InetSocketAddress(PORT))
        wifi?.bindSocket(socket)
        addressesChanged()
        refresh()
        Thread({ receiveLoop() }, "ptt-link").start()
    }

    // region sending
    /** Queues a packet for every member of the channel. */
    fun send(packet: Packet) {
        val data = packet.encode()
        val through = tunnel
        if (through != null) {
            through.send(data)
            return
        }
        queue {
            val targets = when {
                mode == NET -> netTargets { true }
                packet.type in DIRECT -> knownLan().ifEmpty { broadcasts }
                else -> broadcasts + knownLan()
            }
            targets.forEach { sendTo(data, it) }
        }
    }

    /** Answers one member at the address it was last heard from. */
    fun reply(id: Int, packet: Packet) {
        val data = packet.encode()
        val through = tunnel
        if (through != null) {
            through.send(data)
            return
        }
        queue {
            val target = if (mode == LAN) synchronized(lanPeers) { lanPeers[id] } else synchronized(peers) { peers[id]?.confirmed }
            target?.let { sendTo(data, it) }
        }
    }

    /** Sends only to NET peers behind NAT, to keep the path open. */
    fun keepAlive(packet: Packet) {
        val data = packet.encode()
        queue { netTargets { it.isFar() }.forEach { sendTo(data, it) } }
    }

    /** Drops NET peers behind NAT that went silent; true while any remain. */
    fun hasFarPeers(): Boolean {
        val oldest = System.currentTimeMillis() - FAR_PEER_MS
        return synchronized(peers) {
            peers.values.removeAll { it.isFar() && it.lastSeen < oldest }
            peers.values.any { it.isFar() }
        }
    }

    /** True while this phone is on a local network. */
    fun hasLan(): Boolean {
        val found = broadcasts
        return found.isNotEmpty()
    }

    /**
     * Sends to every address of the local network, since sleeping phones get no broadcasts.
     * Packets to unused addresses fill the socket for seconds, so this uses its own socket and thread.
     */
    fun sweep(packet: Packet) {
        if (tunnel != null) {
            return
        }
        val data = packet.encode()
        Thread({
            try {
                val targets = localIpv4().flatMap { Subnet.hosts(it.address.address, it.networkPrefixLength.toInt()) }
                DatagramSocket().use { own ->
                    wifi?.bindSocket(own)
                    targets.forEach { own.send(DatagramPacket(data, data.size, InetAddress.getByAddress(it), PORT)) }
                }
            } catch (e: IOException) {
                Log.e(TAG, "sweep: " + e.message)
            }
        }, "ptt-sweep").start()
    }

    private fun knownLan(): List<SocketAddress> {
        val known = synchronized(lanPeers) { lanPeers.values.toList() }
        return known.distinct()
    }

    private fun netTargets(wanted: (Peer) -> Boolean): List<SocketAddress> {
        val found = synchronized(peers) { peers.values.filter(wanted).flatMap { peer -> peer.confirmed?.let { listOf(it) } ?: peer.candidates } }
        return found.distinct()
    }

    /** Queues a packet as a broadcast on every local subnet, in either mode. */
    fun broadcast(packet: Packet) {
        val data = packet.encode()
        queue { broadcasts.forEach { sendTo(data, it) } }
    }

    /** Re-reads broadcast addresses; in NET mode also asks STUN for the public address again. */
    fun refresh() {
        queue {
            broadcasts = localIpv4().map { InetSocketAddress(it.broadcast, PORT) }
            if (mode == NET) {
                resolve(Stun.HOST, Stun.PORT)?.let { sendTo(Stun.request(), it) }
            }
        }
    }

    /** Re-reads this phone's addresses; true when they differ from the last call. */
    fun addressesChanged(): Boolean {
        val all = interfaces().flatMap { it.interfaceAddresses }.filter { mode == NET || it.address is Inet4Address }
        val found = all.map { it.toString() }.sorted().joinToString()
        val changed = found != localAddresses
        localAddresses = found
        broadcasts = localIpv4().map { InetSocketAddress(it.broadcast, PORT) }
        return changed
    }

    /** Forgets LAN addresses after a network change. */
    fun forgetLan() {
        synchronized(lanPeers) { lanPeers.clear() }
        refresh()
    }

    /**
     * Adds or updates a NET peer and punches toward it.
     * @param candidates "host port" pairs separated by commas.
     */
    fun addPeer(id: Int, candidates: String, hello: Packet) {
        queue {
            val list = candidates.split(',').mapNotNull { pair ->
                val parts = pair.trim().split(' ')
                if (parts.size == 2) resolve(parts[0], parts[1].toIntOrNull() ?: 0) else null
            }
            synchronized(peers) {
                val confirmed = peers[id]?.confirmed?.takeIf { it in list }
                peers[id] = Peer(list, confirmed, System.currentTimeMillis())
            }
            val data = hello.encode()
            list.forEach { sendTo(data, it) }
        }
    }

    /** Forgets a NET peer. */
    fun removePeer(id: Int) {
        synchronized(peers) { peers.remove(id) }
        synchronized(lanPeers) { lanPeers.remove(id) }
    }

    /** This phone's NET candidates: public address, local IPv4 and global IPv6, as for addPeer. */
    fun candidates(): String {
        val port = socket.localPort
        val local = interfaces().flatMap { it.inetAddresses.toList() }
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && (it is Inet4Address || it is Inet6Address && !it.isSiteLocalAddress) }
            .map { (it.hostAddress ?: "").substringBefore('%') + " " + port }
        return (listOf(publicAddress).filter { it.isNotEmpty() } + local).joinToString(",")
    }

    private fun resolve(host: String, port: Int): SocketAddress? {
        return try {
            InetSocketAddress(wifi?.getByName(host) ?: InetAddress.getByName(host), port)
        } catch (e: IOException) {
            Log.e(TAG, "resolve: " + e.message)
            null
        }
    }

    private fun queue(task: () -> Unit) {
        try {
            worker.execute(task)
        } catch (e: RejectedExecutionException) {
            Log.e(TAG, "link closed")
        }
    }

    private fun sendTo(data: ByteArray, target: SocketAddress) {
        try {
            socket.send(DatagramPacket(data, data.size, target))
        } catch (e: IOException) {
            Log.e(TAG, "send: " + e.message)
        }
    }
    // endregion sending

    // region receiving
    /** Stops after queued sends finish and frees the port. */
    fun close() {
        running = false
        queue { socket.close() }
        worker.shutdown()
    }

    private fun receiveLoop() {
        val buffer = ByteArray(2048)
        val datagram = DatagramPacket(buffer, buffer.size)
        while (running) {
            try {
                socket.receive(datagram)
            } catch (e: IOException) {
                if (running) {
                    Log.e(TAG, "receive: " + e.message)
                    Thread.sleep(ERROR_PAUSE_MS)
                }
                continue
            }
            if (mode == NET && Stun.isResponse(buffer, datagram.length)) {
                onStun(Stun.parse(buffer, datagram.length))
                continue
            }
            val packet = Packet.decode(buffer, datagram.length) ?: continue
            if (packet.sender != selfId) {
                if (packet.type != Packet.INVITE) remember(packet.sender, datagram.socketAddress)
                onPacket(packet)
            }
        }
    }

    /** LAN members always listen on PORT, whatever port a search came from. */
    private fun remember(id: Int, source: SocketAddress) {
        if (mode == LAN) {
            val address = (source as InetSocketAddress).address
            synchronized(lanPeers) { lanPeers[id] = InetSocketAddress(address, PORT) }
            return
        }
        synchronized(peers) {
            peers[id]?.let {
                it.confirmed = source
                it.lastSeen = System.currentTimeMillis()
            }
        }
    }

    private fun onStun(address: String?) {
        if (address != null && address != publicAddress) {
            publicAddress = address
            onPublic(address)
        }
    }
    // endregion receiving
}
