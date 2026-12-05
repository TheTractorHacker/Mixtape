package com.opentune.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/**
 * The Wi-Fi network cast devices live on. With a VPN running (Tailscale, say) Android sends a connection to a
 * local address through the VPN, where the TV can't be reached, so cast sockets are tied to the Wi-Fi itself.
 */
internal object CastNet {
    @Volatile var wifi: Network? = null
        private set

    @Volatile private var requested: Network? = null
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun refresh(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        // Ask for the Wi-Fi properly: Android only lets an app use a network it requested, with a VPN running.
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        requested = null
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { requested = network }
            override fun onLost(network: Network) { if (requested == network) requested = null }
        }
        callback = cb
        runCatching {
            cm.requestNetwork(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),
                cb,
            )
        }.onFailure { note = "request failed: ${it.javaClass.simpleName} ${it.message}" }
        wifi = runCatching {
            cm.allNetworks.firstOrNull { n ->
                cm.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true
            }
        }.getOrNull()
    }

    /** What was found and whether binding worked, for the error shown when a connection fails. */
    @Volatile var note = "not looked"

    fun describe(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "no manager"
        return runCatching {
            cm.allNetworks.joinToString(",") { n ->
                val c = cm.getNetworkCapabilities(n)
                listOf("WIFI" to NetworkCapabilities.TRANSPORT_WIFI, "VPN" to NetworkCapabilities.TRANSPORT_VPN, "CELL" to NetworkCapabilities.TRANSPORT_CELLULAR, "ETH" to NetworkCapabilities.TRANSPORT_ETHERNET)
                    .filter { c?.hasTransport(it.second) == true }.joinToString("+") { it.first }.ifEmpty { "other" }
            }
        }.getOrElse { "error ${it.message}" }
    }

    fun bind(socket: java.net.Socket) {
        // The requested network turns up a moment after asking.
        val until = System.currentTimeMillis() + 2000
        while (requested == null && System.currentTimeMillis() < until) Thread.sleep(50)
        val tries = listOfNotNull(requested?.let { it to "requested" }, wifi?.let { it to "listed" }).distinctBy { it.first }
        if (tries.isEmpty()) { note = "no wifi network"; return }
        val results = mutableListOf<String>()
        for ((n, how) in tries) {
            val failure = runCatching { n.bindSocket(socket) }.exceptionOrNull()
            if (failure == null) { note = "$how bound"; return }
            results += "$how failed: ${failure.message?.substringAfterLast(": ")}"
        }
        note = results.joinToString(" / ")
    }

    fun bind(socket: java.net.DatagramSocket) { runCatching { (requested ?: wifi)?.bindSocket(socket) } }
}
