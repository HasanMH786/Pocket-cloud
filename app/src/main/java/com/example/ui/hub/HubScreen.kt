package com.example.ui.hub

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.cloud.LinkedNode
import com.example.data.cloud.NetworkNode
import com.example.data.local.SavedPeerEntity
import com.example.network.DiscoveredPeer
import com.example.network.ProximityState
import com.example.server.ServerRuntimeState
import com.example.ui.CloudUiState
import com.example.ui.components.PocketCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalPocketCloudExtras
import com.example.ui.theme.StatusOnlineGreen
import com.example.ui.theme.StatusThermalAmber

@Composable
fun HubScreen(
    serverState: ServerRuntimeState,
    proximityState: ProximityState,
    hubNodesState: CloudUiState<List<NetworkNode>>,
    linkedNodesState: CloudUiState<List<LinkedNode>>,
    savedPeers: List<SavedPeerEntity>,
    onToggleServer: (Boolean) -> Unit,
    onQrDecoded: (String) -> Unit,
    onJoinByCodeOrHost: (String) -> Unit,
    onStartRadar: () -> Unit,
    onConnectPeer: (DiscoveredPeer) -> Unit,
    onShareCredentialsNearby: () -> Unit,
    onOpenAiArchitect: () -> Unit
) {
    val context = LocalContext.current
    val extras = LocalPocketCloudExtras.current
    var showJoinSheet by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf(false) }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onToggleServer(true)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            SectionHeader(
                title = "Network Hub",
                subtitle = "24/7 Mobile Cloud & Proximity Mesh",
                trailing = {
                    Button(
                        onClick = { showJoinSheet = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("hub_plus_join_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Join or share", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Join")
                    }
                }
            )
        }

        // Hero Server Control Card
        item {
            PocketCard {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(145.dp)
                        .clip(RoundedCornerShape(14.dp))
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_cloud_hub_hero),
                        contentDescription = "PocketCloud Node",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                                )
                            )
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPill(
                            label = if (serverState.running) "Server Live" else "Standby",
                            dotColor = if (serverState.running) StatusOnlineGreen else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        StatusPill(
                            label = serverState.serverCode,
                            dotColor = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (serverState.running) serverState.baseUrl else "Tap switch to host",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Relay: ${proximityState.relayStatus}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = serverState.running,
                            onCheckedChange = { enable ->
                                if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    onToggleServer(enable)
                                }
                            },
                            modifier = Modifier.testTag("server_power_switch")
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Telemetry Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelemetryTile(
                        label = "Battery",
                        value = "${serverState.batteryPct}%",
                        sub = if (serverState.charging) "Charging" else serverState.thermalStatus,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryTile(
                        label = "Bandwidth",
                        value = "${serverState.bandwidthKbps} KB/s",
                        sub = "${serverState.activeWsClients} WS live",
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryTile(
                        label = "Free",
                        value = serverState.freeStorageLabel,
                        sub = if (proximityState.mDnsActive) "mDNS On" else "Local",
                        modifier = Modifier.weight(1f)
                    )
                }

                if (serverState.running) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("PocketCloud URL", serverState.baseUrl))
                                copiedNotice = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.ContentCopy, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (copiedNotice) "Copied!" else "Copy Portal URL")
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(serverState.baseUrl)))
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.OpenInBrowser, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Web Portal")
                        }
                    }
                }
            }
        }

        // Quick Tools Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { showJoinSheet = true },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("hub_qr_nfc_button")
                ) {
                    Icon(Icons.Filled.QrCode2, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("QR / NFC")
                }
                OutlinedButton(
                    onClick = onOpenAiArchitect,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("hub_ai_architect_button")
                ) {
                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("AI Architect")
                }
            }
        }

        // Linked Network Hub Nodes (Firestore)
        item {
            SectionHeader(
                title = "Shared Network Nodes",
                subtitle = "Live status synced across your Hub"
            )
        }

        when (hubNodesState) {
            is CloudUiState.Loading -> {
                item {
                    PocketCard {
                        Text("Syncing Hub nodes...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            is CloudUiState.Error -> {
                item {
                    PocketCard {
                        Text(hubNodesState.message, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            is CloudUiState.Success -> {
                val nodes = hubNodesState.data
                if (nodes.isEmpty()) {
                    item {
                        PocketCard {
                            Text(
                                "Turn on your server above to publish this phone to your Network Hub.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(nodes, key = { it.id }) { node ->
                        PocketCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(Icons.Filled.Devices, null, tint = MaterialTheme.colorScheme.primary)
                                    Column {
                                        Text("${node.ownerName} • ${node.deviceName}", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            "${node.serverCode} • ${node.localIp}:${node.port} • ${node.batteryPct}% (${node.thermalStatus})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                StatusPill(
                                    label = if (node.online) "Online" else "Offline",
                                    dotColor = if (node.online) StatusOnlineGreen else StatusThermalAmber
                                )
                            }
                        }
                    }
                }
            }
        }

        // Linked Peers (Cloud + Local)
        val cloudLinked = (linkedNodesState as? CloudUiState.Success)?.data.orEmpty()
        if (cloudLinked.isNotEmpty() || savedPeers.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Linked Peers",
                    subtitle = "Tap to open companion portal"
                )
            }
            items(cloudLinked, key = { "cloud_${it.id}" }) { peer ->
                PocketCard(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://${peer.host}:${peer.port}")))
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(peer.displayName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${peer.transport} • ${peer.serverCode} • ${peer.host}:${peer.port}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://${peer.host}:${peer.port}")))
                            }
                        }) {
                            Icon(Icons.Filled.OpenInBrowser, contentDescription = "Open peer portal")
                        }
                    }
                }
            }
        }
    }

    if (showJoinSheet) {
        JoinHubSheet(
            serverState = serverState,
            proximityState = proximityState,
            onDismiss = { showJoinSheet = false },
            onQrDecoded = onQrDecoded,
            onJoinByCodeOrHost = onJoinByCodeOrHost,
            onStartRadar = onStartRadar,
            onConnectPeer = onConnectPeer,
            onShareCredentialsNearby = onShareCredentialsNearby
        )
    }
}

@Composable
private fun TelemetryTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier
) {
    val extras = LocalPocketCloudExtras.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(extras.elevatedSurface)
            .border(1.dp, extras.hairlineBorder, RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
