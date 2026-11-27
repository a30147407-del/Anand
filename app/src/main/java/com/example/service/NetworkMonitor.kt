package com.example.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class NetworkMonitor(context: Context) {
  private val connectivityManager =
    context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

  private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
  val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

  private val callback =
    object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) {
        _isOnline.value = checkCurrentConnectivity()
      }

      override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
        _isOnline.value = hasUsableInternet(capabilities) || checkCurrentConnectivity()
      }

      override fun onLost(network: Network) {
        _isOnline.value = checkCurrentConnectivity()
      }
    }

  init {
    try {
      val request =
        NetworkRequest.Builder()
          .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
          .build()
      connectivityManager.registerNetworkCallback(request, callback)
    } catch (_: Exception) {
      _isOnline.value = checkCurrentConnectivity()
    }
  }

  private fun hasUsableInternet(caps: NetworkCapabilities): Boolean {
    val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val notSuspended =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
      } else {
        true
      }
    return hasInternet && notSuspended
  }

  fun checkCurrentConnectivity(): Boolean {
    return try {
      val active = connectivityManager.activeNetwork ?: return false
      val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
      if (hasUsableInternet(caps)) return true
      // If active network is a local VPN without VALIDATED/NOT_SUSPENDED, inspect all networks
      @Suppress("DEPRECATION")
      connectivityManager.allNetworks.any { net ->
        val netCaps = connectivityManager.getNetworkCapabilities(net)
        netCaps != null &&
          !netCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
          hasUsableInternet(netCaps)
      }
    } catch (_: Exception) {
      false
    }
  }

  fun unregister() {
    try {
      connectivityManager.unregisterNetworkCallback(callback)
    } catch (_: Exception) {}
  }
}
