package com.example

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

class TetheringService : Service() {

    private val notificationId = 8800
    private val channelId = "speed_tether_channel"

    private var proxyEngine: TetherProxyEngine? = null
    private var serviceJob = Job()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)
    
    private var lastRxBytes = 0L
    private var lastTxBytes = 0L
    
    private val lastLatencies = java.util.concurrent.CopyOnWriteArrayList<Int>()
    private val recentHosts = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var statsTickCount = 0

    companion object {
        private val _serviceState = MutableStateFlow(ServiceState())
        val serviceState = _serviceState.asStateFlow()

        private val _liveLogs = MutableStateFlow<List<String>>(emptyList())
        val liveLogs = _liveLogs.asStateFlow()

        fun log(message: String) {
            val current = _liveLogs.value.toMutableList()
            if (current.size > 200) {
                current.removeAt(0)
            }
            // Add timestamp
            val timeString = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
            current.add("[$timeString] $message")
            _liveLogs.value = current
        }

        fun clearLogs() {
            _liveLogs.value = emptyList()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: "START"
        if (action == "STOP") {
            stopForegroundService()
            return START_NOT_STICKY
        }

        val port = intent?.getIntExtra("PORT", 8000) ?: 8000
        val bufferSize = intent?.getIntExtra("BUFFER_SIZE", 65536) ?: 65536
        val dnsOpt = intent?.getBooleanExtra("DNS_OPT", true) ?: true

        startForegroundService(port, bufferSize, dnsOpt)
        return START_NOT_STICKY
    }

    private fun startForegroundService(port: Int, bufferSize: Int, dnsOpt: Boolean) {
        // Initial Notification
        val notification = createNotification("Initializing secure tunnel...", "0 KB/s - Used: 0 MB")
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                notificationId, 
                notification, 
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(notificationId, notification)
        }

        // Initialize and Start Engine
        lastRxBytes = 0L
        lastTxBytes = 0L
        lastLatencies.clear()
        recentHosts.clear()
        statsTickCount = 0
        
        clearLogs()
        log("Activating secure, unthrottled tunnel...")

        proxyEngine = TetherProxyEngine(
            port = port,
            socketBufferSize = bufferSize,
            dnsOptimization = dnsOpt,
            onSpeedUpdate = { rx, tx ->
                // Handled in ticker to avoid flow flooding
            },
            onLogMessage = { message ->
                log(message)
            },
            onClientConnected = { ip ->
                log("✦ Client connected: $ip")
                updateActiveClients()
            },
            onClientDisconnected = { ip ->
                log("✦ Client disconnected: $ip")
                updateActiveClients()
            },
            onLatencyMeasured = { latency ->
                if (lastLatencies.size >= 15) {
                    lastLatencies.removeAt(0)
                }
                lastLatencies.add(latency)
                val avg = if (lastLatencies.isNotEmpty()) lastLatencies.average().toInt() else 0
                _serviceState.value = _serviceState.value.copy(avgLatencyMs = avg)
            },
            onTargetHostConnect = { host ->
                if (!recentHosts.contains(host)) {
                    if (recentHosts.size >= 5) {
                        recentHosts.removeAt(0)
                    }
                    recentHosts.add(host)
                    _serviceState.value = _serviceState.value.copy(activeTunnelHosts = recentHosts.toList())
                }
            }
        ).apply {
            start()
        }

        _serviceState.value = ServiceState(
            isRunning = true,
            port = port,
            socketBufferSize = bufferSize,
            dnsOptimization = dnsOpt,
            avgLatencyMs = 0,
            activeTunnelHosts = emptyList(),
            throughputHistoryRx = List(20) { 0L },
            throughputHistoryTx = List(20) { 0L }
        )

        // Start Ticker
        startStatsTicker()
    }

    private fun startStatsTicker() {
        serviceScope.launch {
            while (isActive) {
                delay(1000)
                val engine = proxyEngine ?: continue
                val curTotalRx = engine.bytesReceived.get()
                val curTotalTx = engine.bytesTransferred.get()

                val rxSpeed = curTotalRx - lastRxBytes
                val txSpeed = curTotalTx - lastTxBytes

                lastRxBytes = curTotalRx
                lastTxBytes = curTotalTx

                statsTickCount++

                // Update latency dynamically in the background every 3 seconds to keep graph active
                if (statsTickCount % 3 == 0) {
                    serviceScope.launch(Dispatchers.IO) {
                        try {
                            val start = System.currentTimeMillis()
                            val s = java.net.Socket()
                            s.connect(java.net.InetSocketAddress("1.1.1.1", 53), 1000)
                            s.close()
                            val latency = (System.currentTimeMillis() - start).toInt()
                            if (lastLatencies.size >= 15) {
                                lastLatencies.removeAt(0)
                            }
                            lastLatencies.add(latency)
                            val avg = lastLatencies.average().toInt()
                            withContext(Dispatchers.Main) {
                                _serviceState.value = _serviceState.value.copy(avgLatencyMs = avg)
                            }
                        } catch (e: Exception) {
                            // ignore background ping exception
                        }
                    }
                }

                // Append speed points to rolling history arrays (last 20 items limit)
                val newHistoryRx = (_serviceState.value.throughputHistoryRx + rxSpeed).takeLast(20)
                val newHistoryTx = (_serviceState.value.throughputHistoryTx + txSpeed).takeLast(20)

                // Update state
                _serviceState.value = _serviceState.value.copy(
                    rxSpeedBytesPerSec = rxSpeed,
                    txSpeedBytesPerSec = txSpeed,
                    totalRxBytes = curTotalRx,
                    totalTxBytes = curTotalTx,
                    throughputHistoryRx = newHistoryRx,
                    throughputHistoryTx = newHistoryTx
                )

                // Update notification
                val rxSpeedStr = formatSpeed(rxSpeed)
                val txSpeedStr = formatSpeed(txSpeed)
                val totalUsedStr = formatData(curTotalRx + curTotalTx)
                
                val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val updatedNotification = createNotification(
                    "Tether Active | Down: $rxSpeedStr | Up: $txSpeedStr",
                    "Connected Clients: ${_serviceState.value.activeClients.size} | Total Used: $totalUsedStr"
                )
                notificationManager.notify(notificationId, updatedNotification)
            }
        }
    }

    private fun updateActiveClients() {
        val clients = proxyEngine?.connectedClients?.keys?.toList() ?: emptyList()
        _serviceState.value = _serviceState.value.copy(
            activeClients = clients
        )
    }

    private fun stopForegroundService() {
        log("Stopping tethering tunnel...")
        proxyEngine?.stop()
        proxyEngine = null
        
        serviceJob.cancel()
        serviceJob = Job()
        
        _serviceState.value = ServiceState(isRunning = false)
        stopForeground(true)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                channelId,
                "Mkmnet Pro Service Channel",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(serviceChannel)
        }
    }

    private fun createNotification(title: String, text: String): Notification {
        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TetheringService::class.java).apply {
            action = "STOP"
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call) // Default Android icon, always exists
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Deactivate Tunnel", stopPendingIntent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .build()
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        return if (bytesPerSec >= 1024 * 1024) {
            String.format("%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
        } else {
            String.format("%.1f KB/s", bytesPerSec / 1024.0)
        }
    }

    private fun formatData(bytes: Long): String {
        return if (bytes >= 1024 * 1024 * 1024) {
            String.format("%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        } else {
            String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        proxyEngine?.stop()
        serviceJob.cancel()
        super.onDestroy()
    }
}

data class ServiceState(
    val isRunning: Boolean = false,
    val port: Int = 8000,
    val socketBufferSize: Int = 65536,
    val dnsOptimization: Boolean = true,
    val rxSpeedBytesPerSec: Long = 0,
    val txSpeedBytesPerSec: Long = 0,
    val totalRxBytes: Long = 0,
    val totalTxBytes: Long = 0,
    val activeClients: List<String> = emptyList(),
    val avgLatencyMs: Int = 0,
    val activeTunnelHosts: List<String> = emptyList(),
    val throughputHistoryRx: List<Long> = emptyList(),
    val throughputHistoryTx: List<Long> = emptyList()
)
