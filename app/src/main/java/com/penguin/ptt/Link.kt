package com.penguin.ptt

import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Serverless UDP transport.
 * LAN: HELLO and BYE are broadcast to every local subnet on PORT; audio goes unicast to each member
 * heard in the last few seconds, because WiFi delays and drops broadcasts, and falls back to broadcast.
 * NET: direct peer to peer; each peer is reached at the candidate address it answers from.
 * Both modes listen on PORT, so LAN invites arrive in either mode.
 * All sends run on one worker thread, so callers may be on the main thread.
 */
class Link(private val mode: Int, private val onPacket: (Packet) -> Unit, private val onPublic: (String) -> Unit) {

    companion object {
        const val LAN = 0
        const val NET = 1
        const val PORT = 40000
        private const val TAG = "PttLink"
        private const val LAN_PEER_MS = 10000L

        private fun interfaces(): List<NetworkInterface> {
            return try {
                NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            } catch (e: IOException) {
                Log.e(TAG, "interfaces: " + e.message)
                emptyList()
            }
        }
    }

    private class Peer(val candidates: List<SocketAddress>, var confirmed: SocketAddress?)

    private val socket = DatagramSocket(null)
    private val worker = Executors.newSingleThreadExecutor()
    private val peers = HashMap<Int, Peer>()
    private val lanPeers = HashMap<Int, Pair<SocketAddress, Long>>()
    @Volatile private var broadcasts: List<SocketAddress> = emptyList()
    @Volatile private var running = true
    @Volatile var publicAddress = ""
        private set

    init {
        socket.reuseAddress = true
        socket.broadcast = true
        socket.bind(InetSocketAddress(PORT))
        refresh()
        Thread({ receiveLoop() }, "ptt-link").start()
    }

    // region sending
    /** Queues a packet for every member of the channel. */
    fun send(packet: Packet) {
        val data = packet.encode()
        queue {
            val targets = if (mode == LAN) lanTargets(packet.type) else synchronized(peers) {
                peers.values.flatMap { peer -> peer.confirmed?.let { listOf(it) } ?: peer.candidates }
            }
            targets.forEach { sendTo(data, it) }
        }
    }

    private fun lanTargets(type: Int): List<SocketAddress> {
        if (type != Packet.AUDIO) {
            return broadcasts
        }
        val now = System.currentTimeMillis()
        val recent = synchronized(lanPeers) { lanPeers.values.filter { now - it.second < LAN_PEER_MS }.map { it.first } }
        return recent.ifEmpty { broadcasts }
    }

    /** Queues a packet as a broadcast on every local subnet, in either mode. */
    fun broadcast(packet: Packet) {
        val data = packet.encode()
        queue { broadcasts.forEach { sendTo(data, it) } }
    }

    /** Re-reads broadcast addresses; in NET mode also asks STUN for the public address again. */
    fun refresh() {
        queue {
            broadcasts = interfaces().flatMap { it.interfaceAddresses }
                .filter { it.address is Inet4Address && it.broadcast != null }
                .map { InetSocketAddress(it.broadcast, PORT) }
            if (mode == NET) {
                resolve(Stun.HOST, Stun.PORT)?.let { sendTo(Stun.request(), it) }
            }
        }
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
            val confirmed = synchronized(peers) { peers[id]?.confirmed }
            synchronized(peers) { peers[id] = Peer(list, confirmed) }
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
            InetSocketAddress(InetAddress.getByName(host), port)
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
                if (running) Log.e(TAG, "receive: " + e.message)
                continue
            }
            if (mode == NET && Stun.isResponse(buffer, datagram.length)) {
                onStun(Stun.parse(buffer, datagram.length))
                continue
            }
            val packet = Packet.decode(buffer, datagram.length) ?: continue
            if (mode == NET && packet.type != Packet.INVITE) {
                synchronized(peers) { peers[packet.sender]?.confirmed = datagram.socketAddress }
            }
            if (mode == LAN && packet.type != Packet.INVITE) {
                synchronized(lanPeers) { lanPeers[packet.sender] = Pair(datagram.socketAddress, System.currentTimeMillis()) }
            }
            onPacket(packet)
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
