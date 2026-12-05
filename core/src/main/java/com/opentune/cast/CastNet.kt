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

    fun bind(socket: java.net.Socket) { runCatching { wifi?.bindSocket(socket) } }
    fun bind(socket: java.net.DatagramSocket) { runCatching { wifi?.bindSocket(socket) } }
}
