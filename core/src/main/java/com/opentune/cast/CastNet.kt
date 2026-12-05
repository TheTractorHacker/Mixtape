package com.opentune.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/**
 * The Wi-Fi network cast devices live on. With a VPN running (Tailscale, say) Android sends a connection to a
 * local address through the VPN, where the TV can't be reached, so cast sockets are tied to the Wi-Fi itself.
 */
internal object CastNet {
    @Volatile var wifi: Network? = null
        private set

    fun refresh(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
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
        val n = wifi
        note = if (n == null) "no wifi network" else runCatching { n.bindSocket(socket); "bound" }.getOrElse { "bind failed: ${it.javaClass.simpleName} ${it.message}" }
    }
    fun bind(socket: java.net.DatagramSocket) { runCatching { wifi?.bindSocket(socket) } }
}
