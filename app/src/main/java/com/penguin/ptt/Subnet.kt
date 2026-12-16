package com.penguin.ptt

import java.net.Inet6Address
import java.net.InetAddress

/** Address rules for the local network. */
object Subnet {

    private const val MAX_HOST_BITS = 8

    // region rules
    /**
     * Every other host address next to this IPv4 address, at most the 254 around it.
     * @param prefix network prefix length, such as 24.
     */
    fun hosts(address: ByteArray, prefix: Int): List<ByteArray> {
        val own = address.fold(0) { sum, byte -> (sum shl 8) or (byte.toInt() and 0xFF) }
        val bits = minOf(32 - prefix, MAX_HOST_BITS)
        if (bits < 2) {
            return emptyList()
        }
        val base = own and (-1 shl bits)
        return (1 until (1 shl bits) - 1).map { base + it }.filter { it != own }
            .map { byteArrayOf((it ushr 24).toByte(), (it ushr 16).toByte(), (it ushr 8).toByte(), it.toByte()) }
    }

    /** True for private and link local addresses, which need no NAT keepalive. */
    fun isNear(address: InetAddress): Boolean {
        val unique = address is Inet6Address && (address.address[0].toInt() and 0xFE) == 0xFC
        return unique || address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress
    }
    // endregion rules
}
