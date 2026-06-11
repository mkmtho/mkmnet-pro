package com.example

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.net.Inet4Address
import java.net.NetworkInterface

class TetherViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext

    // Collect states directly from the Tethering Service companion object
    val serviceState: StateFlow<ServiceState> = TetheringService.serviceState
    val liveLogs: StateFlow<List<String>> = TetheringService.liveLogs

    // Previews and format flags derived from the service flow state
    val formattedRxSpeed: StateFlow<String> = serviceState.map { state ->
        formatSpeed(state.rxSpeedBytesPerSec)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "0.0 KB/s")

    val formattedTxSpeed: StateFlow<String> = serviceState.map { state ->
        formatSpeed(state.txSpeedBytesPerSec)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "0.0 KB/s")

    val formattedTotalRx: StateFlow<String> = serviceState.map { state ->
        formatData(state.totalRxBytes)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "0.00 MB")

    val formattedTotalTx: StateFlow<String> = serviceState.map { state ->
        formatData(state.totalTxBytes)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "0.00 MB")

    val formattedTotalData: StateFlow<String> = serviceState.map { state ->
        formatData(state.totalRxBytes + state.totalTxBytes)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "0.00 MB")

    fun toggleTethering(port: Int, bufferSize: Int, dnsOpt: Boolean) {
        val currentState = serviceState.value
        if (currentState.isRunning) {
            // Stop
            val intent = Intent(context, TetheringService::class.java).apply {
                action = "STOP"
            }
            context.startService(intent)
        } else {
            // Start
            val intent = Intent(context, TetheringService::class.java).apply {
                putExtra("PORT", port)
                putExtra("BUFFER_SIZE", bufferSize)
                putExtra("DNS_OPT", dnsOpt)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    // Resolves IP address on Wi-Fi Direct or Local Wi-Fi network interface
    fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            val candidates = mutableListOf<String>()
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                val addresses = networkInterface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (!address.isLoopbackAddress && address is Inet4Address) {
                        val ip = address.hostAddress ?: continue
                        
                        // Wi-Fi or Hotspot interfaces typically have prefixes or specific subnet schemes
                        val name = networkInterface.name.lowercase()
                        if (name.contains("wlan") || name.contains("ap") || name.contains("p2p")) {
                            return ip // highest priority
                        }
                        candidates.add(ip)
                    }
                }
            }
            if (candidates.isNotEmpty()) {
                return candidates.first()
            }
        } catch (e: Exception) {
            // fall back
        }
        return "192.168.49.1" // Standard Android default fallback IP for local groups
    }

    // Utility formats
    private fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024 * 1024 -> String.format("%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024 -> String.format("%.1f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    private fun formatData(bytes: Long): String {
        return when {
            bytes >= 1024 * 1024 * 1024 -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        }
    }

    // copy config helper
    fun copyToClipboard(text: String, label: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(context, "$label Copied to Clipboard!", Toast.LENGTH_SHORT).show()
    }
}
