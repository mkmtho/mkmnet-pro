package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                Scaffold(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) { innerPadding ->
                    TetherScreen(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TetherScreen(
    modifier: Modifier = Modifier,
    viewModel: TetherViewModel = viewModel()
) {
    val serviceState by viewModel.serviceState.collectAsState()
    val liveLogs by viewModel.liveLogs.collectAsState()

    val rxSpeed by viewModel.formattedRxSpeed.collectAsState()
    val txSpeed by viewModel.formattedTxSpeed.collectAsState()
    val totalData by viewModel.formattedTotalData.collectAsState()
    val totalRx by viewModel.formattedTotalRx.collectAsState()
    val totalTx by viewModel.formattedTotalTx.collectAsState()

    // Config states
    var portInput by remember { mutableStateOf("8000") }
    var selectedBufferIndex by remember { mutableStateOf(2) } // 64KB
    var dnsOptEnabled by remember { mutableStateOf(true) }

    val bufferSizes = listOf(32768, 49152, 65536, 131072, 262144)
    val bufferLabels = listOf("32 KB", "48 KB", "64 KB (Opt)", "128 KB", "262 KB (Max)")

    var showConfigDialog by remember { mutableStateOf(false) }

    val localIp = remember(serviceState.isRunning) { viewModel.getLocalIpAddress() }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // App Header
        AppHeaderSection()

        // Connection Glow Panel
        TetherStateCard(
            isRunning = serviceState.isRunning,
            rxSpeed = rxSpeed,
            txSpeed = txSpeed,
            totalData = totalData,
            clientCount = serviceState.activeClients.size,
            onToggle = {
                val parsedPort = portInput.toIntOrNull() ?: 8000
                viewModel.toggleTethering(
                    port = parsedPort,
                    bufferSize = bufferSizes[selectedBufferIndex],
                    dnsOpt = dnsOptEnabled
                )
            }
        )

        // Real-Time Telemetry Dashboard Component
        RealTimeTelemetryCard(
            isRunning = serviceState.isRunning,
            avgLatencyMs = serviceState.avgLatencyMs,
            rxHistory = serviceState.throughputHistoryRx,
            txHistory = serviceState.throughputHistoryTx,
            activeHosts = serviceState.activeTunnelHosts,
            currentRx = rxSpeed,
            currentTx = txSpeed
        )

        // Local Host Information (Proxy Details)
        if (serviceState.isRunning) {
            ProxyInfoCard(
                ipAddress = localIp,
                port = serviceState.port,
                bufferLabel = bufferLabels[bufferSizes.indexOf(serviceState.socketBufferSize).coerceIn(0, bufferLabels.lastIndex)],
                onCopyIp = { viewModel.copyToClipboard(localIp, "IP Address") },
                onCopyPort = { viewModel.copyToClipboard(serviceState.port.toString(), "Proxy Port") }
            )
        }

        // Connection Instructions (Tab-like expandable cards)
        InstructionsSection(
            ipAddress = localIp,
            port = if (serviceState.isRunning) serviceState.port else portInput.toIntOrNull() ?: 8000,
            onCopyProxyString = { command -> viewModel.copyToClipboard(command, "Config Script") }
        )

        // Config Controls
        ConfigPanelCard(
            port = portInput,
            dnsOpt = dnsOptEnabled,
            bufferLabel = bufferLabels[selectedBufferIndex],
            isRunning = serviceState.isRunning,
            onOpenSettings = { if (!serviceState.isRunning) showConfigDialog = true }
        )

        // Log Console
        ConsoleLogCard(liveLogs = liveLogs)
    }

    // Config Dialog
    if (showConfigDialog) {
        AlertDialog(
            onDismissRequest = { showConfigDialog = false },
            title = {
                Text(
                    "Optimized Tunnel Presets",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter { c -> c.isDigit() } },
                        label = { Text("Proxy Server Port") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    Text(
                        "Socket Buffer Optimization",
                        fontWeight = FontWeight.Medium,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bufferLabels.forEachIndexed { index, label ->
                            val selected = selectedBufferIndex == index
                            FilterChip(
                                selected = selected,
                                onClick = { selectedBufferIndex = index },
                                label = { Text(label) }
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Fast Secure DNS",
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                "Bypass carrier DNS filters with Secure 1.1.1.1 Lookup.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = dnsOptEnabled,
                            onCheckedChange = { dnsOptEnabled = it }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showConfigDialog = false }) {
                    Text("Apply Optimization", color = MaterialTheme.colorScheme.primary)
                }
            }
        )
    }
}

@Composable
fun AppHeaderSection() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Mkmnet ",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Pro",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            Text(
                text = "Unthrottled Tunnel Socket Proxy v1.1",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Pulse Green indicator
        Box(
            modifier = Modifier
                .size(12.dp)
                .background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(6.dp))
        )
    }
}

@Composable
fun TetherStateCard(
    isRunning: Boolean,
    rxSpeed: String,
    txSpeed: String,
    totalData: String,
    clientCount: Int,
    onToggle: () -> Unit
) {
    // Dynamic border depending on activation state
    val borderColor = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tether_state_card"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.5.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Speed Circle/Gauge
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(160.dp)
                    .drawBehind {
                        drawCircle(
                            color = SlateBorder,
                            style = Stroke(width = 8.dp.toPx())
                        )
                        if (isRunning) {
                            // animated glowing circle
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    colors = listOf(CyanPrimary, EmeraldSecondary, CyanPrimary)
                                ),
                                style = Stroke(width = 8.dp.toPx())
                            )
                        }
                    }
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (isRunning) rxSpeed else "DEACTIVATED",
                        fontSize = if (isRunning) 22.sp else 16.sp,
                        fontWeight = FontWeight.Black,
                        color = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (isRunning) {
                        Text(
                            text = "Download",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Up: $txSpeed",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }

            // High-Performance Info Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = totalData,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Total Shared",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(32.dp)
                        .background(MaterialTheme.colorScheme.outline)
                )

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$clientCount Devices",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (clientCount > 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Active Clients",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Dynamic Secure Switch Toggle
            SecureTunnelToggle(
                isRunning = isRunning,
                onToggle = onToggle,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
fun SecureTunnelToggle(
    isRunning: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val transition = updateTransition(targetState = isRunning, label = "SecureTunnelToggleState")
    
    val trackBgColor by transition.animateColor(
        transitionSpec = { tween(durationMillis = 300) },
        label = "trackBgColor"
    ) { active ->
        if (active) Color(0xFF022C22) else Color(0xFF0F172A)
    }
    
    val borderColor by transition.animateColor(
        transitionSpec = { tween(durationMillis = 300) },
        label = "borderColor"
    ) { active ->
        if (active) Color(0xFF10B981) else Color(0xFF1E293B)
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("secure_state_toggle_component"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF020617)),
        border = BorderStroke(1.2.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // State header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = if (isRunning) Color(0xFF10B981) else Color(0xFF94A3B8),
                                shape = RoundedCornerShape(4.dp)
                            )
                    )
                    Text(
                        text = if (isRunning) "DYNAMIC TCP GATEWAY SECURED" else "TUNNEL ROUTER OFFLINE",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isRunning) Color(0xFF10B981) else Color(0xFF94A3B8),
                        letterSpacing = 0.5.sp
                    )
                }

                Box(
                    modifier = Modifier
                        .background(
                            color = if (isRunning) Color(0xFF10B981).copy(alpha = 0.15f) else Color(0xFF64748B).copy(alpha = 0.15f),
                            shape = RoundedCornerShape(20.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (isRunning) "ONLINE" else "MUTED",
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Black,
                        color = if (isRunning) Color(0xFF10B981) else Color(0xFF94A3B8)
                    )
                }
            }

            // Interactive track slider
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(trackBgColor)
                    .border(1.dp, borderColor.copy(alpha = 0.6f), RoundedCornerShape(28.dp))
                    .clickable { onToggle() }
                    .testTag("toggle_tether_button")
                    .padding(4.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                val maxAvailableWidth = maxWidth
                val thumbSize = 48.dp
                val targetOffset = maxAvailableWidth - thumbSize - 8.dp
                
                val animatedOffset by animateDpAsState(
                    targetValue = if (isRunning) targetOffset else 4.dp,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessLow
                    ),
                    label = "sliderThumbOffset"
                )

                // Track background guide lines decoration
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isRunning) "SLIDE LEFT TO DISCONNECT" else "SLIDE RIGHT TO ESTABLISH",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.sp,
                        color = if (isRunning) Color(0xFFEF4444).copy(alpha = 0.8f) else Color(0xFF06B6D4)
                    )
                }

                // Smooth sliding thumb
                Box(
                    modifier = Modifier
                        .offset(x = animatedOffset)
                        .size(thumbSize)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            brush = Brush.radialGradient(
                                listOf(
                                    if (isRunning) Color(0xFF34D399) else Color(0xFF475569),
                                    if (isRunning) Color(0xFF059669) else Color(0xFF334155)
                                )
                            )
                        )
                        .border(
                            width = 1.dp,
                            color = if (isRunning) Color.White.copy(alpha = 0.6f) else Color(0xFF475569),
                            shape = RoundedCornerShape(24.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isRunning) "🟢" else "🔒",
                        fontSize = 16.sp
                    )
                }
            }

            // Security Checklist Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .background(if (isRunning) Color(0xFF10B981) else Color(0xFFEF4444), RoundedCornerShape(2.dp))
                    )
                    Text(
                        text = "Anti-DPI Shield",
                        fontSize = 9.sp,
                        color = Color(0xFF64748B)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .background(if (isRunning) Color(0xFF10B981) else Color(0xFF64748B), RoundedCornerShape(2.dp))
                    )
                    Text(
                        text = "Dynamic Buffers",
                        fontSize = 9.sp,
                        color = Color(0xFF64748B)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .background(if (isRunning) Color(0xFF10B981) else Color(0xFF64748B), RoundedCornerShape(2.dp))
                    )
                    Text(
                        text = "1.1.1.1 Safeguard",
                        fontSize = 9.sp,
                        color = Color(0xFF64748B)
                    )
                }
            }
        }
    }
}

@Composable
fun ProxyInfoCard(
    ipAddress: String,
    port: Int,
    bufferLabel: String,
    onCopyIp: () -> Unit,
    onCopyPort: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "⚡ CONFIGURE YOUR CLIENT HOST",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 1.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("HTTP/HTTPS Proxy IP Address", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(ipAddress, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
                Button(
                    onClick = onCopyIp,
                    colors = ButtonDefaults.buttonColors(containerColor = SlateBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Copy", fontSize = 11.sp)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Server Tunnel Port", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(port.toString(), fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
                Button(
                    onClick = onCopyPort,
                    colors = ButtonDefaults.buttonColors(containerColor = SlateBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Copy", fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
fun ConfigPanelCard(
    port: String,
    dnsOpt: Boolean,
    bufferLabel: String,
    isRunning: Boolean,
    onOpenSettings: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "TUNNEL SETTINGS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "Port: $port | Buffer: $bufferLabel | Secure DNS: ${if (dnsOpt) "ON" else "OFF"}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconButton(
                onClick = onOpenSettings,
                enabled = !isRunning
            ) {
                Text(
                    text = "⚙️",
                    fontSize = 20.sp,
                    color = if (isRunning) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun InstructionsSection(
    ipAddress: String,
    port: Int,
    onCopyProxyString: (String) -> Unit
) {
    var selectedTab by remember { mutableStateOf(0) }
    val tabs = listOf("Windows", "macOS", "Universal/Browser")

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "CONNECTIVITY INSTRUCTIONS",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.secondary,
                letterSpacing = 1.sp
            )

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color.Transparent,
                divider = {}
            ) {
                tabs.forEachIndexed { index, label ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    )
                }
            }

            AnimatedContent(
                targetState = selectedTab,
                label = "instruction_anim"
            ) { tab ->
                when (tab) {
                    0 -> WindowsInstructions(ipAddress, port, onCopyProxyString)
                    1 -> MacInstructions(ipAddress, port, onCopyProxyString)
                    2 -> UniversalInstructions(ipAddress, port)
                }
            }
        }
    }
}

@Composable
fun WindowsInstructions(ip: String, port: Int, onCopy: (String) -> Unit) {
    val portalUrl = "http://$ip:$port"
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "🚀 INSTANT CARRIER BYPASS CLIENT FOR WINDOWS",
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            fontSize = 11.sp
        )
        Text(
            "1. Connect your Windows PC to the phone's Wi-Fi Hotspot / Direct network.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "2. Open any browser on your computer and navigate to the portal:",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SlateDeepSurface, RoundedCornerShape(8.dp))
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = portalUrl,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { onCopy(portalUrl) },
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text("Copy Link", fontSize = 11.sp)
            }
        }

        Text(
            "3. Click \"Download Windows Companion Installer\" and run the .bat file.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "4. A dedicated 'Mkmnet Pro Tunnel' shortcut will be created on your Desktop. Launch it to toggle unthrottled routing and Cloudflare DNS in 1 click!",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Note: The server must be RUNNING (Active) on your phone for the link to load and download.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary
        )
    }
}

@Composable
fun MacInstructions(ip: String, port: Int, onCopy: (String) -> Unit) {
    val macCommand = "networksetup -setwebproxy Wi-Fi $ip $port; networksetup -setsecurewebproxy Wi-Fi $ip $port"
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Configure macOS proxy instantly via Terminal:", fontSize = 12.sp)
        Text(
            "1. Connect your Mac to the phone's hotspot.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "2. Paste this command in Terminal to bypass cellular restrictions instantly:",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SlateDeepSurface, RoundedCornerShape(8.dp))
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "networksetup -setwebproxy...",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { onCopy(macCommand) },
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text("Copy Cmd", fontSize = 10.sp)
            }
        }
    }
}

@Composable
fun UniversalInstructions(ip: String, port: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Manual Config (Smart TVs, Consoles, Browsers):", fontSize = 12.sp)
        Text(
            "1. Connect the client device to your phone hotspot.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "2. Open Advanced Network Settings on the device.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "3. Set Proxy configuration to: Manual.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "4. Enter IP Address: $ip and Port: $port",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            "Supports high speed HTTP, HTTPS traffic seamlessly.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun ConsoleLogCard(liveLogs: List<String>) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SlateDeepSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                "SYSTEM CONSOLE & METRIC TUNNELING",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.secondary,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(bottom = 6.dp)
            )

            if (liveLogs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Captured log packages list empty.\nActivate the tunnel to stream packages.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(liveLogs.reversed()) { log ->
                        Text(
                            text = log,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = if (log.contains("Client connected") || log.contains("Tunnel connecting"))
                                MaterialTheme.colorScheme.primary
                            else if (log.contains("failed") || log.contains("error"))
                                CoralRedStop
                            else
                                MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RealTimeTelemetryCard(
    isRunning: Boolean,
    avgLatencyMs: Int,
    rxHistory: List<Long>,
    txHistory: List<Long>,
    activeHosts: List<String>,
    currentRx: String,
    currentTx: String
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("realtime_telemetry_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📡 REAL-TIME TUNNEL TELEMETRY",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 1.sp
                )
                
                // Connection Status Pulse Badge
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = if (isRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                shape = RoundedCornerShape(4.dp)
                            )
                    )
                    Text(
                        text = if (isRunning) "ACTIVE TUNNEL" else "STANDBY",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        color = if (isRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Stats row (Latency, Packet Speed, Active Links)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Latency Stat Block
                Column(
                    modifier = Modifier
                        .weight(1.0f)
                        .background(SlateDeepSurface, RoundedCornerShape(12.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "TUNNEL LATENCY",
                        fontSize = 8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isRunning) {
                            if (avgLatencyMs > 0) "$avgLatencyMs ms" else "Measuring..."
                        } else {
                            "-- ms"
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black,
                        color = if (isRunning && avgLatencyMs > 0) {
                            if (avgLatencyMs < 45) Color(0xFF10B981) else Color(0xFFF59E0B)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isRunning) {
                            if (avgLatencyMs in 1..44) "🟢 EXCELLENT RTT"
                            else if (avgLatencyMs >= 45) "🟡 STABLE TUNNEL"
                            else "SYNCING METRIC"
                        } else {
                            "OFFLINE"
                        },
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Throughput Stat Block
                Column(
                    modifier = Modifier
                        .weight(1.0f)
                        .background(SlateDeepSurface, RoundedCornerShape(12.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "LIVE THROUGHPUT",
                        fontSize = 8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isRunning) "D: $currentRx" else "D: --",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (isRunning) "U: $currentTx" else "U: --",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            // Throughput Stream Chart Area
            Text(
                "BANDWIDTH REALTIME GRAPH (Emerald: Down | Cyan: Up)",
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 0.5.sp
            )
            ThroughputChart(
                rxHistory = if (isRunning) rxHistory else List(20) { 0L },
                txHistory = if (isRunning) txHistory else List(20) { 0L }
            )

            // Active Host Channels
            Text(
                "ACTIVE DATA PIPELINES (LAST 5 HOOKS)",
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 0.5.sp,
                modifier = Modifier.padding(top = 4.dp)
            )

            if (isRunning && activeHosts.isNotEmpty()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SlateDeepSurface, RoundedCornerShape(12.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .padding(8.dp)
                ) {
                    activeHosts.reversed().forEach { host ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "⚡ $host",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                            Box(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    "ESTABLISHED",
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SlateDeepSurface, RoundedCornerShape(12.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isRunning) {
                            "Awaiting connected clients to flow data...\nChannels are actively standing by."
                        } else {
                            "Establish target pathways to track connection hooks."
                        },
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
fun ThroughputChart(
    rxHistory: List<Long>,
    txHistory: List<Long>,
    modifier: Modifier = Modifier
) {
    val localRx = remember(rxHistory) { rxHistory.toList() }
    val localTx = remember(txHistory) { txHistory.toList() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(115.dp)
            .background(Color(0xFF020617), RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .padding(8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height

            // 1. Draw horizontal gridlines (3 gridlines)
            val gridColor = Color(0xFF1E293B)
            for (i in 1..3) {
                val y = height * (i / 4f)
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(width, y),
                    strokeWidth = 1f
                )
            }

            // Standardize peak scale
            val maxSpeed = (localRx.maxOrNull() ?: 0L).coerceAtLeast(localTx.maxOrNull() ?: 0L).coerceAtLeast(1024L) // min 1 KB/s scale
            val pointsCount = 20

            fun drawSpeedLine(history: List<Long>, color: Color, fillAlpha: Float) {
                if (history.size < 2) return
                val path = androidx.compose.ui.graphics.Path()
                val fillPath = androidx.compose.ui.graphics.Path()

                val stepX = width / (pointsCount - 1)
                
                history.forEachIndexed { index, value ->
                    val x = index * stepX
                    val pct = value.toFloat() / maxSpeed.toFloat()
                    val y = height - (pct * height * 0.82f) - 4.dp.toPx()

                    if (index == 0) {
                        path.moveTo(x, y)
                        fillPath.moveTo(x, height)
                        fillPath.lineTo(x, y)
                    } else {
                        path.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }

                    if (index == history.lastIndex) {
                        fillPath.lineTo(x, height)
                    }
                }

                fillPath.lineTo(0f, height)
                fillPath.close()

                drawPath(
                    path = path,
                    color = color,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                )

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(color.copy(alpha = fillAlpha), Color.Transparent)
                    )
                )
            }

            // Draw Rx (Download in Emerald Green)
            drawSpeedLine(localRx, Color(0xFF10B981), 0.15f)

            // Draw Tx (Upload in Cyan/Blue)
            drawSpeedLine(localTx, Color(0xFF06B6D4), 0.10f)
        }

        // Live labels overlay
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                "20s real-time feed",
                fontSize = 8.sp,
                color = Color(0xFF475569),
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
            )
            Text(
                "Dynamic Scaling",
                fontSize = 8.sp,
                color = Color(0xFF475569),
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(end = 4.dp, bottom = 2.dp)
            )
        }
    }
}
