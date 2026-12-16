package com.penguin.ptt

import android.util.Log
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The WiFi channel through the PC app, for when this phone cannot reach the WiFi itself.
 * One TCP connection carries the same packets, each after a 2 byte length. The PC sends an empty frame when ready.
 * It gives up after a few tries until retry(), so a missing PC costs no battery.
 * @param proxy the phone's HTTP proxy, such as the one of PhoneBox, or null to connect directly.
 * @param onState called from the tunnel thread when the PC is found or lost.
 */
class Tunnel(private val hosts: () -> List<String>, private val proxy: () -> InetSocketAddress?,
             private val onPacket: (Packet) -> Unit, private val onState: () -> Unit) {

    companion object {
        const val PORT = 8769
        const val TRIES = 4
        private const val TAG = "PttTunnel"
        private const val CONNECT_MS = 2500
        private const val READY_MS = 5000
        private const val PAUSE_MS = 2000L
        private const val QUEUE = 25
        private const val MAX_HEAD = 4096

        // region format
        /** One packet with its length in front. */
        fun frame(data: ByteArray): ByteArray {
            return byteArrayOf((data.size ushr 8).toByte(), data.size.toByte()) + data
        }

        /** True when a proxy's answer opens the connection. */
        fun isOpened(head: String): Boolean {
            val parts = head.substringBefore("\r\n").split(' ')
            return parts[0].startsWith("HTTP/") && parts.getOrNull(1) == "200"
        }
        // endregion format
    }

    private val wake = Semaphore(0)
    private val writer = ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS, ArrayBlockingQueue(QUEUE), ThreadPoolExecutor.DiscardOldestPolicy())
    @Volatile private var running = true
    @Volatile private var socket: Socket? = null

    init {
        Thread({ loop() }, "ptt-tunnel").start()
    }

    // region control
    /** True while the PC passes packets on. */
    fun isUp(): Boolean {
        val current = socket
        return current != null && running
    }

    /** Queues a packet; when the connection stalls the oldest ones are dropped. */
    fun send(data: ByteArray) {
        val target = socket ?: return
        try {
            writer.execute { write(target, data) }
        } catch (e: RejectedExecutionException) {
            Log.e(TAG, "tunnel closed")
        }
    }

    /** Looks for the PC again now, if it is not connected. */
    fun retry() {
        if (socket == null) {
            wake.release()
        }
    }

    /** Stops after queued packets are sent. */
    fun close() {
        running = false
        wake.release()
        writer.execute { socket?.close() }
        writer.shutdown()
    }
    // endregion control

    // region connection
    private fun loop() {
        var misses = 0
        while (running) {
            val found = open()
            misses = if (found == null) misses + 1 else 0
            if (found != null) {
                serve(found)
            }
            if (misses >= TRIES) {
                wake.drainPermits()
                wake.acquire()
                misses = 0
            } else if (running) {
                wake.tryAcquire(PAUSE_MS shl misses, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun open(): Socket? {
        val via = proxy()
        return hosts().asSequence().filter { running }.firstNotNullOfOrNull { connect(it, via.takeIf { _ -> it != Updater.USB_HOST }) }
    }

    private fun connect(host: String, via: InetSocketAddress?): Socket? {
        val made = Socket()
        try {
            made.tcpNoDelay = true
            made.keepAlive = true
            made.connect(via ?: InetSocketAddress(host, PORT), CONNECT_MS)
            made.soTimeout = READY_MS
            if ((via == null || passProxy(made, host)) && DataInputStream(made.getInputStream()).readUnsignedShort() == 0) {
                made.soTimeout = 0
                return made
            }
        } catch (e: IOException) {
            Log.i(TAG, "$host: " + e.message)
        }
        made.close()
        return null
    }

    private fun passProxy(made: Socket, host: String): Boolean {
        val target = (if (':' in host) "[$host]" else host) + ":" + PORT
        made.getOutputStream().write("CONNECT $target HTTP/1.1\r\nHost: $target\r\n\r\n".toByteArray())
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val next = made.getInputStream().read()
            if (next < 0 || head.length > MAX_HEAD) return false
            head.append(next.toChar())
        }
        return isOpened(head.toString())
    }

    private fun serve(found: Socket) {
        socket = found
        onState()
        try {
            val input = DataInputStream(found.getInputStream().buffered())
            while (running) {
                val data = ByteArray(input.readUnsignedShort())
                input.readFully(data)
                Packet.decode(data, data.size)?.let { onPacket(it) }
            }
        } catch (e: IOException) {
            Log.i(TAG, "lost: " + e.message)
        }
        socket = null
        found.close()
        if (running) {
            onState()
        }
    }

    private fun write(target: Socket, data: ByteArray) {
        try {
            target.getOutputStream().write(frame(data))
        } catch (e: IOException) {
            Log.i(TAG, "write: " + e.message)
            target.close()
        }
    }
    // endregion connection
}
