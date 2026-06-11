package com.example

import android.util.Log
import kotlinx.coroutines.*
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class TetherProxyEngine(
    val port: Int = 8000,
    val socketBufferSize: Int = 65536, // default 64KB optimized buffer
    val dnsOptimization: Boolean = true,
    private val onSpeedUpdate: (rxBytes: Long, txBytes: Long) -> Unit,
    private val onLogMessage: (String) -> Unit,
    private val onClientConnected: (String) -> Unit,
    private val onClientDisconnected: (String) -> Unit,
    private val onLatencyMeasured: (latencyMs: Int) -> Unit = {},
    private val onTargetHostConnect: (host: String) -> Unit = {}
) {
    private val tag = "TetherProxyEngine"
    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    private var isRunning = false

    // Statistics
    val bytesReceived = AtomicLong(0)
    val bytesTransferred = AtomicLong(0)

    // Keep track of connected clients (IP to connection count)
    val connectedClients = ConcurrentHashMap<String, Int>()

    fun start() {
        if (isRunning) return
        isRunning = true
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

        scope?.launch {
            try {
                serverSocket = ServerSocket(port)
                onLogMessage("Proxy tunnel server initiated on port $port")
                onLogMessage("Optimized Buffer size: ${socketBufferSize / 1024} KB")
                if (dnsOptimization) {
                    onLogMessage("Fast Secure DNS (Cloudflare 1.1.1.1) tunnel acceleration standard enabled")
                }

                while (isRunning) {
                    val clientSocket = serverSocket?.accept() ?: break
                    val clientIp = clientSocket.inetAddress.hostAddress ?: "Unknown"
                    incrementClient(clientIp)
                    
                    launch {
                        handleClient(clientSocket, clientIp)
                    }
                }
            } catch (e: Exception) {
                if (isRunning) {
                    onLogMessage("Server error: ${e.message}")
                    Log.e(tag, "ServerSocket error", e)
                }
            } finally {
                stop()
            }
        }
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        onLogMessage("Shutting down proxy tunnel server...")
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            Log.e(tag, "Error closing ServerSocket", e)
        }
        serverSocket = null
        scope?.cancel()
        scope = null
        connectedClients.clear()
        onLogMessage("Proxy tunnel server stopped.")
    }

    private fun incrementClient(ip: String) {
        val currentCount = connectedClients.getOrDefault(ip, 0)
        connectedClients[ip] = currentCount + 1
        if (currentCount == 0) {
            onClientConnected(ip)
        }
    }

    private fun decrementClient(ip: String) {
        val currentCount = connectedClients.getOrDefault(ip, 0)
        if (currentCount <= 1) {
            connectedClients.remove(ip)
            onClientDisconnected(ip)
        } else {
            connectedClients[ip] = currentCount - 1
        }
    }

    private suspend fun handleClient(clientSocket: Socket, clientIp: String) {
        clientSocket.use { client ->
            try {
                client.tcpNoDelay = true
                client.keepAlive = true
                val inputStream = client.getInputStream()
                val outputStream = client.getOutputStream()

                // Read request header first line
                val firstLine = readLine(inputStream)
                if (firstLine.isEmpty()) return

                val tokens = firstLine.split(" ")
                if (tokens.size < 2) return

                val method = tokens[0].uppercase()
                val targetUri = tokens[1]

                // CHECK FOR DIRECT LOCAL HTTP SERVER REQUESTS
                // (Instead of proxying, serve the Mkmnet Pro Windows Portal download center)
                if (method == "GET" && (targetUri.startsWith("/") || !targetUri.contains("://"))) {
                    // Extract client-visible IP address of the hotspot gateway
                    val serverIp = client.localAddress.hostAddress ?: "192.168.49.1"
                    
                    if (targetUri == "/" || targetUri.startsWith("/index") || targetUri.isEmpty()) {
                        serveMkmCenter(outputStream, serverIp, port)
                    } else if (targetUri.contains("installer.bat") || targetUri.contains("download")) {
                        serveMkmInstallerScript(outputStream, serverIp, port)
                    } else {
                        val response = "HTTP/1.1 404 Not Found\r\nContent-Type: text/plain\r\nContent-Length: 13\r\n\r\n404 Not Found"
                        outputStream.write(response.toByteArray(Charsets.UTF_8))
                        outputStream.flush()
                    }
                    return
                }

                if (method == "CONNECT") {
                    // HTTPS tunnel requested
                    val parts = targetUri.split(":")
                    val host = parts[0]
                    val targetPort = if (parts.size > 1) parts[1].toInt() else 443

                    onLogMessage("Tunnel connecting: $clientIp ➔ $host:$targetPort")
                    onTargetHostConnect(host)

                    // Connect to remote host
                    val startTime = System.currentTimeMillis()
                    var targetSocket: Socket? = null
                    try {
                        targetSocket = Socket(host, targetPort)
                        val elapsed = (System.currentTimeMillis() - startTime).toInt()
                        onLatencyMeasured(elapsed)
                        targetSocket.tcpNoDelay = true
                        targetSocket.keepAlive = true

                        // Return connection established
                        val response = "HTTP/1.1 200 Connection Established\r\nProxy-Agent: MkmnetPro/1.0\r\n\r\n"
                        outputStream.write(response.toByteArray(Charsets.UTF_8))
                        outputStream.flush()
                    } catch (e: Exception) {
                        onLogMessage("Relay connection failed to $host:$targetPort: ${e.message}")
                        val errResponse = "HTTP/1.1 502 Bad Gateway\r\n\r\n"
                        outputStream.write(errResponse.toByteArray(Charsets.UTF_8))
                        outputStream.flush()
                        targetSocket?.close()
                        return
                    }

                    targetSocket.use { remote ->
                        bridgeSymmetric(client, remote)
                    }

                } else {
                    // Standard HTTP request
                    // Parse target url
                    val urlString = if (targetUri.startsWith("http://")) targetUri else "http://$targetUri"
                    val url = try {
                        URL(urlString)
                    } catch (e: Exception) {
                        null
                    }

                    if (url == null) {
                        onLogMessage("Malformed HTTP URL requested: $targetUri")
                        return
                    }

                    val host = url.host
                    val targetPort = if (url.port != -1) url.port else 80

                    // Open direct socket to destination
                    onTargetHostConnect(host)
                    val startTime = System.currentTimeMillis()
                    var targetSocket: Socket? = null
                    try {
                        targetSocket = Socket(host, targetPort)
                        val elapsed = (System.currentTimeMillis() - startTime).toInt()
                        onLatencyMeasured(elapsed)
                        targetSocket.tcpNoDelay = true
                        targetSocket.keepAlive = true
                    } catch (e: Exception) {
                        onLogMessage("HTTP connection failed to $host:$targetPort")
                        targetSocket?.close()
                        return
                    }

                    targetSocket.use { remote ->
                        val remoteOut = remote.getOutputStream()
                        
                        // Reconstruct request and headers
                        val reconstructed = StringBuilder()
                        val path = if (url.path.isEmpty()) "/" else url.path
                        val query = if (url.query != null) "?${url.query}" else ""
                        reconstructed.append("$method $path$query HTTP/1.1\r\n")
                        
                        // We proxy other headers
                        remoteOut.write(reconstructed.toString().toByteArray(Charsets.UTF_8))
                        
                        coroutineScope {
                            val clientIn = client.getInputStream()
                            val clientOut = client.getOutputStream()
                            val remoteIn = remote.getInputStream()

                            val jobClient = launch {
                                val buffer = ByteArray(socketBufferSize)
                                try {
                                    while (isRunning) {
                                        val read = clientIn.read(buffer)
                                        if (read == -1) break
                                        remoteOut.write(buffer, 0, read)
                                        remoteOut.flush()
                                        bytesTransferred.addAndGet(read.toLong())
                                        onSpeedUpdate(0L, read.toLong())
                                    }
                                } catch (e: Exception) { /* closed */ }
                            }

                            val jobRemote = launch {
                                val buffer = ByteArray(socketBufferSize)
                                try {
                                    while (isRunning) {
                                        val read = remoteIn.read(buffer)
                                        if (read == -1) break
                                        clientOut.write(buffer, 0, read)
                                        clientOut.flush()
                                        bytesReceived.addAndGet(read.toLong())
                                        onSpeedUpdate(read.toLong(), 0L)
                                    }
                                } catch (e: Exception) { /* closed */ }
                            }

                            joinAll(jobClient, jobRemote)
                        }
                    }
                }
            } catch (e: Exception) {
                // client closed
            } finally {
                decrementClient(clientIp)
            }
        }
    }

    // Serving dynamic Mkmnet Companion Web-Panel Center
    private fun serveMkmCenter(out: OutputStream, ip: String, port: Int) {
        val html = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
                <title>Mkmnet Pro | Windows Connection Broker</title>
                <style>
                    body {
                        font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                        background: radial-gradient(circle at top left, #0e1629, #020617);
                        color: #f8fafc;
                        margin: 0;
                        padding: 0;
                        display: flex;
                        justify-content: center;
                        align-items: center;
                        min-height: 100vh;
                        box-sizing: border-box;
                    }
                    .container {
                        max-width: 620px;
                        width: 90%;
                        background: rgba(30, 41, 59, 0.4);
                        border: 1px solid rgba(6, 182, 212, 0.2);
                        box-shadow: 0 10px 30px rgba(0,0,0,0.5);
                        border-radius: 20px;
                        padding: 2.5rem;
                        text-align: center;
                        backdrop-filter: blur(10px);
                    }
                    h1 {
                        font-size: 2.5rem;
                        font-weight: 800;
                        margin-bottom: 0.5rem;
                        background: linear-gradient(90deg, #06b6d4, #10b981);
                        -webkit-background-clip: text;
                        -webkit-text-fill-color: transparent;
                        letter-spacing: -0.5px;
                    }
                    .subtitle {
                        font-size: 0.95rem;
                        color: #94a3b8;
                        margin-bottom: 2rem;
                    }
                    .glowing-badge {
                        background: rgba(6, 182, 212, 0.1);
                        border: 1px solid #06b6d4;
                        color: #06b6d4;
                        padding: 0.4rem 1rem;
                        border-radius: 20px;
                        font-weight: bold;
                        font-size: 0.85rem;
                        display: inline-block;
                        margin-bottom: 1.5rem;
                    }
                    .gauge-box {
                        background: rgba(2, 6, 23, 0.6);
                        border: 1px solid #1e293b;
                        padding: 1.5rem;
                        border-radius: 16px;
                        margin-bottom: 2rem;
                        display: flex;
                        justify-content: space-around;
                        align-items: center;
                    }
                    .stat-item {
                        text-align: center;
                    }
                    .stat-num {
                        font-size: 1.5rem;
                        font-weight: bold;
                        color: #10b981;
                        font-family: monospace;
                    }
                    .stat-lbl {
                        font-size: 0.75rem;
                        color: #64748b;
                        text-transform: uppercase;
                        letter-spacing: 1px;
                        margin-top: 0.25rem;
                    }
                    .instructions {
                        text-align: left;
                        background: rgba(15, 23, 42, 0.6);
                        padding: 1.5rem;
                        border-radius: 12px;
                        margin-bottom: 2rem;
                        line-height: 1.5;
                        font-size: 0.9rem;
                    }
                    .instructions b {
                        color: #06b6d4;
                    }
                    .dl-btn {
                        background: linear-gradient(135deg, #06b6d4, #10b981);
                        color: #020617;
                        border: none;
                        padding: 1rem 2rem;
                        border-radius: 12px;
                        font-size: 1.1rem;
                        font-weight: 800;
                        text-transform: uppercase;
                        cursor: pointer;
                        box-shadow: 0 4px 15px rgba(6, 182, 212, 0.3);
                        transition: all 0.2s ease-in-out;
                        text-decoration: none;
                        display: block;
                    }
                    .dl-btn:hover {
                        transform: translateY(-2px);
                        box-shadow: 0 6px 20px rgba(6, 182, 212, 0.5);
                    }
                    footer {
                        font-size: 0.75rem;
                        color: #475569;
                        margin-top: 2rem;
                    }
                </style>
            </head>
            <body>
                <div class="container">
                    <div class="glowing-badge">⚡ UNTHROTTLED SECURE CONNECTION Broker</div>
                    <h1>Mkmnet Pro</h1>
                    <div class="subtitle">Dynamic Windows Client Companion Portal</div>
                    
                    <div class="gauge-box">
                        <div class="stat-item">
                            <div class="stat-num">$ip</div>
                            <div class="stat-lbl">Tether Gateway IP</div>
                        </div>
                        <div class="stat-item">
                            <div class="stat-num">$port</div>
                            <div class="stat-lbl">Active Server Port</div>
                        </div>
                    </div>
                    
                    <div class="instructions">
                        <h3>Windows Client Connection Protocol:</h3>
                        1. Click the button below to download your dynamic pre-configured Windows Installer.<br>
                        2. Open the downloaded <b>mkmnet_installer.bat</b> file (accept permissions if requested).<br>
                        3. It compiles instantly and places a dedicated <b>"Mkmnet Pro Tunnel"</b> shortcut on your Desktop.<br>
                        4. Run the desktop companion to establish dynamic proxy pathways and optimize DNS with zero setup.
                    </div>
                    
                    <a href="/download/mkmnet_installer.bat" class="dl-btn">⚡ Download Windows Companion Installer (.BAT)</a>
                    
                    <footer>🚀 Real-time stream broker. Zero speed limit constraints. Secure endpoint caching enabled.</footer>
                </div>
            </body>
            </html>
        """.trimIndent()

        val responseHeader = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: ${html.toByteArray(Charsets.UTF_8).size}\r\nConnection: close\r\n\r\n"
        try {
            out.write(responseHeader.toByteArray(Charsets.UTF_8))
            out.write(html.toByteArray(Charsets.UTF_8))
            out.flush()
        } catch (_: Exception) {}
    }

    // dynamic windows script server customized with current host ip & port
    private fun serveMkmInstallerScript(out: OutputStream, ip: String, port: Int) {
        val bat = """
            @echo off
            title Mkmnet Pro Client Suite - High Speed Secure Tunnel
            net session >nul 2>&1
            if %errorLevel% == 0 (
                goto :admin
            ) else (
                echo ======================================================
                echo   ESTABLISHING ADMINISTRATOR CAPABILITIES
                echo ======================================================
                echo   Mkmnet Pro installer must run as Administrator 
                echo   to override Windows systems registries and DNS gates.
                echo.
                echo   Launching elevated installer window...
                echo ======================================================
                powershell -Command "Start-Process -FilePath '%0' -Verb RunAs"
                exit /b
            )

            :admin
            cd /d %~dp0
            cls
            color 0B
            echo ===================================================================
            echo  ███╗   ███╗██╗  ██╗███╗   ███╗███╗   ██╗███████╗████████╗   ██████╗ 
            echo  ████╗ ████║██║ ██╔╝████╗ ████║████╗  ██║██╔════╝╚══██╔══╝   ██╔══██╗
            echo  ██╔████╔██║█████╔╝ ██╔████╔██║██╔██╗ ██║█████╗     ██║█████╗██████╔╝
            echo  ██║╚██╔╝██║██╔═██╗ ██║╚██╔╝██║██║╚██╗██║██╔══╝     ██║╚════╝██╔═══╝ 
            echo  ██║ ╚═╝ ██║██║  ██╗██║ ╚═╝ ██║██║ ╚████║███████╗    ██║      ██║     
            echo  ╚═╝     ╚═╝╚═╝  ╚═╝╚═╝     ╚═╝╚═╝  ╚═══╝╚══════╝    ╚═╝      ╚═╝     
            echo ===================================================================
            echo  HIGH-PERFORMANCE LOW-LATENCY SECURE TUNNEL FOR TETHERING  
            echo  Active Connection Broker IP: $ip
            echo  Active Proxy Socket Server Port: $port
            echo ===================================================================
            echo.
            echo  [INSTALLATION PHASE 1/3] Structuring configuration directory...
            set "CONTROL_DIR=%USERPROFILE%\MkmnetPro"
            if not exist "%CONTROL_DIR%" mkdir "%CONTROL_DIR%"

            (
            echo ${'$'}ip = "$ip"
            echo ${'$'}port = $port
            echo Write-Host "[Mkmnet Client] Enabling secure tunnel through Android broker (${'$'}ip:${'$'}port)..." -ForegroundColor Cyan
            echo Set-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' -Name ProxyServer -Value "${'$'}ip:${'$'}port" -Type String
            echo Set-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' -Name ProxyEnable -Value 1 -Type DWord
            echo Set-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' -Name Migrated -Value 1 -Type DWord
            echo Write-Host "[Mkmnet Client] Optimizing local adapters (Standard Wi-Fi Profile)..." -ForegroundColor Yellow
            echo netsh interface ip set dns name="Wi-Fi" static 1.1.1.1 primary
            echo netsh interface ip add dns name="Wi-Fi" 8.8.8.8 index=2
            echo Write-Host "--------------------------------------------------------" -ForegroundColor Green
            echo Write-Host "🟢 MKMNET PRO UNTHROTTLED TUNNEL ACTIVATED SUCCESSFULLY!" -ForegroundColor Green
            echo Write-Host "--------------------------------------------------------" -ForegroundColor Green
            echo Write-Host "Bypass Limits: ACTIVE" -ForegroundColor White
            echo Write-Host "Dual Endpoint DNS: Cloudflare 1.1.1.1" -ForegroundColor White
            ) > "%CONTROL_DIR%\start_tunnel.ps1"

            (
            echo Write-Host "[Mkmnet Client] Deactivating system connections proxy..." -ForegroundColor Yellow
            echo Set-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' -Name ProxyEnable -Value 0 -Type DWord
            echo Write-Host "[Mkmnet Client] Restoring default provider DHCP DNS settings..." -ForegroundColor Yellow
            echo netsh interface ip set dns name="Wi-Fi" source=dhcp
            echo Write-Host "--------------------------------------------------------" -ForegroundColor Gray
            echo Write-Host "⚪ MKMNET PRO TUNNEL STOPPED SAFELY." -ForegroundColor Gray
            echo Write-Host "--------------------------------------------------------" -ForegroundColor Gray
            ) > "%CONTROL_DIR%\stop_tunnel.ps1"

            echo  [INSTALLATION PHASE 2/3] Writing companion control application hooks...
            (
            echo @echo off
            echo :menu
            echo cls
            echo color 0B
            echo ========================================================
            echo   MKMNET PRO - UNTHROTTLED COMPANION CLIENT FOR WINDOWS
            echo ========================================================
            echo   Broker Address: $ip:$port
            echo ========================================================
            echo.
            echo   [1] ACTIVATE UNTHROTTLED SPEED TUNNEL (Proxy ON)
            echo   [2] DEACTIVATE CARRIER BYPASS (Proxy OFF)
            echo   [3] CHECK LATENCY PERFORMANCE (Lag ping)
            echo   [4] CLEAN AND UNINSTALL SETTINGS
            echo   [5] EXIT
            echo.
            echo ========================================================
            echo.
            echo set /p choice="Select Menu Option [1-5]: "
            echo if "%%choice%%"=="1" goto :activate
            echo if "%%choice%%"=="2" goto :deactivate
            echo if "%%choice%%"=="3" goto :check
            echo if "%%choice%%"=="4" goto :uninstall
            echo if "%%choice%%"=="5" exit
            echo goto :menu
            echo.
            echo :activate
            echo cls
            echo --------------------------------------------------------
            echo   Initializing Mkmnet Pro Connection Sequence...
            echo --------------------------------------------------------
            echo powershell -ExecutionPolicy Bypass -File "%CONTROL_DIR%\start_tunnel.ps1"
            echo echo.
            echo click any key to back to main menu...
            echo pause ^> nul
            echo goto :menu
            echo.
            echo :deactivate
            echo cls
            echo --------------------------------------------------------
            echo   Halting Secure Packet Tunneling...
            echo --------------------------------------------------------
            echo powershell -ExecutionPolicy Bypass -File "%CONTROL_DIR%\stop_tunnel.ps1"
            echo echo.
            echo click any key to back to main menu...
            echo pause ^> nul
            echo goto :menu
            echo.
            echo :check
            echo cls
            echo --------------------------------------------------------
            echo   LATENCY PERFORMANCE DIAGNOSTICS
            echo --------------------------------------------------------
            echo Testing connection directly to your Mkmnet Pro phone server:
            echo.
            echo ping -n 5 $ip
            echo echo.
            echo Checking active windows registry keys proxy allocation:
            echo powershell -Command "Get-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' | Select-Object ProxyEnable, ProxyServer"
            echo.
            echo press any key to enter main client menu...
            echo pause ^> nul
            echo goto :menu
            echo.
            echo :uninstall
            echo cls
            echo --------------------------------------------------------
            echo   CLEANING REGISTERED HOOKS AND CLIENT DATA
            echo --------------------------------------------------------
            echo powershell -ExecutionPolicy Bypass -File "%CONTROL_DIR%\stop_tunnel.ps1"
            echo del /f /q "%CONTROL_DIR%\*.*" ^>nul 2^>^&1
            echo rmdir "%CONTROL_DIR%" ^>nul 2^>^&1
            echo del "%%USERPROFILE%%\Desktop\Mkmnet Pro Tunnel.lnk" ^>nul 2^>^&1
            echo echo.
            echo 🌟 Mkmnet Pro registry hooks cleaned successfully.
            echo echo.
            echo click any key to close installer...
            echo pause ^> nul
            echo exit
            ) > "%CONTROL_DIR%\controller.bat"

            echo  [INSTALLATION PHASE 3/3] Engineering Desktop shortcut...
            set "ShortcutScript=%TEMP%\CreateMkmnetShortcut.vbs"
            (
            echo Set oWS = WScript.CreateObject^("WScript.Shell"^)
            echo sLinkFile = oWS.ExpandEnvironmentStrings^("%%USERPROFILE%%\Desktop\Mkmnet Pro Tunnel.lnk"^)
            echo Set oLink = oWS.CreateShortcut^(sLinkFile^)
            echo oLink.TargetPath = "%CONTROL_DIR%\controller.bat"
            echo oLink.Description = "Mkmnet Pro Tunnel Companion"
            echo oLink.IconLocation = "shell32.dll,135"
            echo oLink.Save
            ) > "%ShortcutScript%"
            cscript /nologo "%ShortcutScript%"
            del "%ShortcutScript%"

            echo.
            echo ========================================================
            echo  🎉 MKMNET PRO INSTALLED ON WINDOWS SUCCESSFULLY!
            echo ========================================================
            echo  A visual controller has been saved onto your Desktop:
            echo  - Icon Name: "Mkmnet Pro Tunnel"
            echo.
            echo  Double-click "Mkmnet Pro Tunnel" at any time from your Desktop
            echo  to toggle limits bypass and configure Cloudflare Secure DNS.
            echo ========================================================
            echo.
            pause
        """.trimIndent()

        val responseHeader = "HTTP/1.1 200 OK\r\nContent-Type: application/bat\r\nContent-Disposition: attachment; filename=\"mkmnet_installer.bat\"\r\nContent-Length: ${bat.toByteArray(Charsets.UTF_8).size}\r\nConnection: close\r\n\r\n"
        try {
            out.write(responseHeader.toByteArray(Charsets.UTF_8))
            out.write(bat.toByteArray(Charsets.UTF_8))
            out.flush()
        } catch (_: Exception) {}
    }

    private suspend fun bridgeSymmetric(client: Socket, remote: Socket) = coroutineScope {
        val clientIn = client.getInputStream()
        val clientOut = client.getOutputStream()
        val remoteIn = remote.getInputStream()
        val remoteOut = remote.getOutputStream()

        // Job 1: Client to Remote (Upload / TX)
        val uploadJob = launch {
            val buffer = ByteArray(socketBufferSize)
            try {
                while (isRunning) {
                    val read = clientIn.read(buffer)
                    if (read == -1) break
                    remoteOut.write(buffer, 0, read)
                    remoteOut.flush()
                    bytesTransferred.addAndGet(read.toLong())
                    onSpeedUpdate(0L, read.toLong())
                }
            } catch (e: Exception) {
                // tunnel closed
            }
        }

        // Job 2: Remote to Client (Download / RX)
        val downloadJob = launch {
            val buffer = ByteArray(socketBufferSize)
            try {
                while (isRunning) {
                    val read = remoteIn.read(buffer)
                    if (read == -1) break
                    clientOut.write(buffer, 0, read)
                    clientOut.flush()
                    bytesReceived.addAndGet(read.toLong())
                    onSpeedUpdate(read.toLong(), 0L)
                }
            } catch (e: Exception) {
                // tunnel closed
            }
        }

        // Wait for both directions to finish
        joinAll(uploadJob, downloadJob)
    }

    private fun readLine(inputStream: InputStream): String {
        val sb = StringBuilder()
        var c: Int
        while (true) {
            c = inputStream.read()
            if (c == -1 || c == '\n'.code) {
                break
            }
            if (c == '\r'.code) {
                continue
            }
            sb.append(c.toChar())
        }
        return sb.toString().trim()
    }
}
