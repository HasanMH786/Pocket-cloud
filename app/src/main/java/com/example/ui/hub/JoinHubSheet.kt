package com.example.ui.hub

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.network.ConnectionManager
import com.example.network.DiscoveredPeer
import com.example.network.ProximityState
import com.example.network.QrScannerView
import com.example.server.ServerRuntimeState
import com.example.ui.components.PocketCard
import com.example.ui.theme.LocalPocketCloudExtras
import com.example.ui.theme.StatusOnlineGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JoinHubSheet(
    serverState: ServerRuntimeState,
    proximityState: ProximityState,
    onDismiss: () -> Unit,
    onQrDecoded: (String) -> Unit,
    onJoinByCodeOrHost: (String) -> Unit,
    onStartRadar: () -> Unit,
    onConnectPeer: (DiscoveredPeer) -> Unit,
    onShareCredentialsNearby: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var codeOrHostInput by remember { mutableStateOf("") }
    var showMyQr by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val extras = LocalPocketCloudExtras.current

    val nearbyPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }.toTypedArray()
    }

    val radarPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) {
            onStartRadar()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Join & Proximity Hub",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("QR") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Code / IP") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("NFC") })
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text("Radar") })
            }

            when (selectedTab) {
                0 -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !showMyQr,
                            onClick = { showMyQr = false },
                            label = { Text("Scan Peer QR") },
                            leadingIcon = { Icon(Icons.Filled.QrCode2, null, Modifier.size(16.dp)) }
                        )
                        FilterChip(
                            selected = showMyQr,
                            onClick = { showMyQr = true },
                            label = { Text("Show My QR") }
                        )
                    }
                    if (showMyQr) {
                        val payload = """{"host":"${serverState.localIp}","port":${serverState.port},"serverCode":"${serverState.serverCode}"}"""
                        val qrBmp = remember(payload) { ConnectionManager.generateQrBitmap(payload) }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (qrBmp != null) {
                                Box(
                                    modifier = Modifier
                                        .size(210.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(androidx.compose.ui.graphics.Color.White)
                                        .padding(12.dp)
                                ) {
                                    Image(bitmap = qrBmp, contentDescription = "Server Join QR Code")
                                }
                            }
                            Text(
                                text = "${serverState.serverCode} • ${serverState.baseUrl}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        QrScannerView(
                            onQrDecoded = { raw ->
                                onQrDecoded(raw)
                                onDismiss()
                            }
                        )
                    }
                }

                1 -> {
                    Text(
                        text = "Enter a 6-character Server Code (e.g. PC-8421) for Cloud/Relay resolution, or a Local IP:Port.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = codeOrHostInput,
                        onValueChange = { codeOrHostInput = it },
                        label = { Text("Server Code or IP:Port") },
                        placeholder = { Text("PC-8421 or 192.168.1.24:8421") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("join_code_input")
                    )
                    Button(
                        onClick = {
                            onJoinByCodeOrHost(codeOrHostInput)
                            onDismiss()
                        },
                        enabled = codeOrHostInput.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("join_connect_button")
                    ) {
                        Text("Connect Node")
                    }
                }

                2 -> {
                    PocketCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Filled.Nfc,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column {
                                Text(
                                    text = when {
                                        !proximityState.nfcSupported -> "NFC hardware not present on this device"
                                        proximityState.nfcEnabled -> "NFC Ready — Tap two phones back-to-back"
                                        else -> "NFC is disabled in Android Settings"
                                    },
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "NDEF MIME payload (${serverState.serverCode} @ ${serverState.localIp}:${serverState.port}) is armed in foreground dispatch.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                3 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val missing = nearbyPermissions.any {
                                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                                }
                                if (missing) {
                                    radarPermLauncher.launch(nearbyPermissions)
                                } else {
                                    onStartRadar()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("scan_radar_button")
                        ) {
                            Icon(Icons.Filled.Radar, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Scan Nearby")
                        }
                        OutlinedButton(
                            onClick = onShareCredentialsNearby,
                            modifier = Modifier.testTag("nearby_share_creds_button")
                        ) {
                            Text("Push Creds")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "mDNS: ${if (proximityState.mDnsActive) "ON" else "OFF"} • Nearby: ${if (proximityState.nearbyDiscovering) "SCANNING" else "IDLE"} • P2P: ${if (proximityState.wifiDirectActive) "ON" else "IDLE"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    proximityState.lastTransferMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = StatusOnlineGreen
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (proximityState.discoveredPeers.isEmpty()) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .border(1.dp, extras.hairlineBorder, RoundedCornerShape(14.dp))
                                        .padding(16.dp)
                                ) {
                                    Text(
                                        text = "No nearby PocketCloud nodes detected yet. Tap Scan Nearby with another device nearby.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            items(proximityState.discoveredPeers, key = { it.id }) { peer ->
                                PocketCard(
                                    onClick = {
                                        if (peer.transport == "WIFI_DIRECT") {
                                            ConnectionManager.connectWifiDirectPeer(peer.host)
                                        }
                                        onConnectPeer(peer)
                                        onDismiss()
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Icon(Icons.Filled.Wifi, null, tint = MaterialTheme.colorScheme.primary)
                                            Column {
                                                Text(peer.name, style = MaterialTheme.typography.titleMedium)
                                                Text(
                                                    "${peer.transport} • ${peer.host}:${peer.port}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Text("Link", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
