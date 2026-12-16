package com.penguin.ptt

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetSocketAddress

/** Reports network changes, such as joining WiFi, moving to mobile data or a VPN starting, without polling. */
class NetworkWatch(context: Context, private val onChange: () -> Unit) {

    companion object {
        private const val SETTLE_MS = 700L
    }

    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val main = Handler(Looper.getMainLooper())
    private val addresses = HashMap<Network, String>()
    private val report = Runnable { onChange() }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            update(network, properties.linkAddresses.map { it.toString() }.sorted().joinToString())
        }

        override fun onLost(network: Network) {
            update(network, null)
        }
    }

    init {
        val request = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        manager.registerNetworkCallback(request, callback, main)
    }

    // region watching
    /** Stops reporting. */
    fun close() {
        main.removeCallbacks(report)
        manager.unregisterNetworkCallback(callback)
    }

    /** The WiFi network, when another app's VPN takes its traffic but lets apps go past it; else null. */
    fun bypass(): Network? {
        if (!isLanBlocked()) {
            return null
        }
        @Suppress("DEPRECATION")
        val wifi = manager.allNetworks.firstOrNull { isWifi(it) } ?: return null
        return try {
            DatagramSocket().use { wifi.bindSocket(it) }
            wifi
        } catch (e: IOException) {
            Log.i("NetworkWatch", "bypass: " + e.message)
            null
        }
    }

    /** The HTTP proxy apps should use now, or null. */
    fun proxy(): InetSocketAddress? {
        val found = manager.defaultProxy ?: return null
        val isFixed = !found.host.isNullOrEmpty() && found.port > 0
        return if (isFixed) InetSocketAddress(found.host, found.port) else null
    }

    private fun isWifi(network: Network): Boolean {
        val found = manager.getNetworkCapabilities(network) ?: return false
        return found.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !found.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    /** True when another app's VPN takes the local traffic, so nobody on this WiFi can be reached over it. */
    fun isLanBlocked(): Boolean {
        val active = manager.activeNetwork ?: return false
        if (manager.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
            return false
        }
        val local = Link.localIpv4().map { it.address }
        val routes = manager.getLinkProperties(active)?.routes.orEmpty()
        return local.any { address -> routes.any { it.matches(address) } }
    }

    private fun update(network: Network, found: String?) {
        val old = if (found == null) addresses.remove(network) else addresses.put(network, found)
        if (old != found) {
            main.removeCallbacks(report)
            main.postDelayed(report, SETTLE_MS)
        }
    }
    // endregion watching
}
