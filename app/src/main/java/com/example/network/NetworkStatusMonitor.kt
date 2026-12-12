package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NetworkStatus(
    val isInternetConnected: Boolean = false,
    val isVpnConnected: Boolean = false
)

/**
 * Monitors real Android internet connectivity and informational-only VPN transport status.
 * VPN status is strictly read-only for UI display and NEVER alters ad requests or traffic.
 */
class NetworkStatusMonitor(context: Context) {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _status = MutableStateFlow(computeCurrentStatus())
    val status: StateFlow<NetworkStatus> = _status.asStateFlow()

    private val allNetworksCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshStatus()
        override fun onLost(network: Network) = refreshStatus()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
            refreshStatus()
        override fun onUnavailable() = refreshStatus()
    }

    @Volatile
    private var isRegistered = false

    fun start() {
        if (isRegistered) return
        refreshStatus()
        try {
            val request = NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            connectivityManager.registerNetworkCallback(request, allNetworksCallback)
            isRegistered = true
        } catch (_: Exception) {
            refreshStatus()
        }
    }

    fun stop() {
        if (!isRegistered) return
        try {
            connectivityManager.unregisterNetworkCallback(allNetworksCallback)
        } catch (_: Exception) {
            // Safe ignore if already unregistered
        } finally {
            isRegistered = false
        }
    }

    fun refreshStatus() {
        _status.value = computeCurrentStatus()
    }

    private fun computeCurrentStatus(): NetworkStatus {
        return try {
            val activeNetwork = connectivityManager.activeNetwork
            val activeCaps = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
            val hasInternet = activeCaps != null &&
                activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

            var vpnActive = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            if (!vpnActive) {
                @Suppress("DEPRECATION")
                val networks = connectivityManager.allNetworks
                vpnActive = networks.any { network ->
                    val caps = connectivityManager.getNetworkCapabilities(network)
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }
            }

            NetworkStatus(
                isInternetConnected = hasInternet,
                isVpnConnected = vpnActive
            )
        } catch (_: Exception) {
            NetworkStatus(isInternetConnected = false, isVpnConnected = false)
        }
    }
}
