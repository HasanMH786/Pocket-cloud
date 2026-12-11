package com.example.network

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

data class DiscoveredPeer(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val serverCode: String,
    val transport: String // "LAN_MDNS", "NEARBY", "WIFI_DIRECT", "NFC", "RELAY"
)

data class ProximityState(
    val mDnsActive: Boolean = false,
    val nearbyAdvertising: Boolean = false,
    val nearbyDiscovering: Boolean = false,
    val wifiDirectActive: Boolean = false,
    val relayConnected: Boolean = false,
    val relayStatus: String = "Standby",
    val nfcSupported: Boolean = false,
    val nfcEnabled: Boolean = false,
    val discoveredPeers: List<DiscoveredPeer> = emptyList(),
    val lastTransferMessage: String? = null
)

object ConnectionManager {
    private const val TAG = "ConnectionManager"
    private const val SERVICE_TYPE = "_pocketcloud._tcp."
    private const val NEARBY_SERVICE_ID = "com.aistudio.pocketcloud.nearby"
    const val NFC_MIME_TYPE = "application/vnd.pocketcloud.connect"

    private val _proximityState = MutableStateFlow(ProximityState())
    val proximityState: StateFlow<ProximityState> = _proximityState.asStateFlow()

    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private var nearbyClient: ConnectionsClient? = null
    private val connectedNearbyEndpoints = mutableSetOf<String>()

    private var wifiP2pManager: WifiP2pManager? = null
    private var wifiP2pChannel: WifiP2pManager.Channel? = null
    private var wifiP2pReceiver: BroadcastReceiver? = null

    private var relaySocket: WebSocket? = null
    private val httpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()

    fun getLocalIpAddress(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidate = interfaces
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { iface ->
                    val n = iface.name.lowercase()
                    when {
                        n.startsWith("wlan") -> 0
                        n.startsWith("ap") || n.startsWith("swlan") -> 1
                        n.startsWith("eth") -> 2
                        else -> 3
                    }
                }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { addr -> addr is Inet4Address && !addr.isLoopbackAddress }
            candidate?.hostAddress ?: "127.0.0.1"
        }.getOrElse { "127.0.0.1" }
    }

    fun registerNsd(context: Context, port: Int, serverCode: String) {
        unregisterNsd(context)
        val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsdManager = manager
        val info = NsdServiceInfo().apply {
            serviceName = "PocketCloud-${serverCode.take(10)}"
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                _proximityState.update { it.copy(mDnsActive = true) }
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                _proximityState.update { it.copy(mDnsActive = false) }
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                _proximityState.update { it.copy(mDnsActive = false) }
            }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun unregisterNsd(context: Context) {
        val mgr = nsdManager ?: (context.getSystemService(Context.NSD_SERVICE) as? NsdManager)
        registrationListener?.let { listener ->
            runCatching { mgr?.unregisterService(listener) }
        }
        registrationListener = null
        _proximityState.update { it.copy(mDnsActive = false) }
    }

    fun startLanDiscovery(context: Context) {
        stopLanDiscovery()
        val mgr = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsdManager = mgr
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains("pocketcloud")) {
                    @Suppress("DEPRECATION")
                    mgr.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = resolved.host?.hostAddress ?: return
                            val code = resolved.serviceName.removePrefix("PocketCloud-")
                            addOrUpdatePeer(
                                DiscoveredPeer(
                                    id = "nsd_${host}_${resolved.port}",
                                    name = resolved.serviceName,
                                    host = host,
                                    port = resolved.port,
                                    serverCode = code,
                                    transport = "LAN_MDNS"
                                )
                            )
                        }
                    })
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        runCatching { mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopLanDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
    }

    // Google Nearby Connections (Bluetooth + Wi-Fi Direct hybrid offline transfer)
    fun startNearbyRadar(context: Context, endpointName: String) {
        val client = Nearby.getConnectionsClient(context.applicationContext)
        nearbyClient = client

        val payloadCallback = object : PayloadCallback() {
            override fun onPayloadReceived(endpointId: String, payload: Payload) {
                if (payload.type == Payload.Type.BYTES) {
                    val text = payload.asBytes()?.toString(Charsets.UTF_8).orEmpty()
                    runCatching {
                        val json = JSONObject(text)
                        val host = json.optString("host", "")
                        val port = json.optInt("port", 8421)
                        val code = json.optString("serverCode", "NEARBY")
                        val name = json.optString("name", "Nearby Peer")
                        if (host.isNotBlank()) {
                            addOrUpdatePeer(
                                DiscoveredPeer(
                                    id = "nearby_$endpointId",
                                    name = name,
                                    host = host,
                                    port = port,
                                    serverCode = code,
                                    transport = "NEARBY"
                                )
                            )
                        }
                        _proximityState.update {
                            it.copy(lastTransferMessage = "Received credentials from $name ($code)")
                        }
                    }.onFailure {
                        _proximityState.update { it.copy(lastTransferMessage = "Nearby payload: $text") }
                    }
                } else if (payload.type == Payload.Type.FILE) {
                    _proximityState.update {
                        it.copy(lastTransferMessage = "Incoming Nearby file received from $endpointId")
                    }
                }
            }

            override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
                if (update.status == PayloadTransferUpdate.Status.SUCCESS) {
                    _proximityState.update {
                        it.copy(lastTransferMessage = "Nearby transfer complete (${update.bytesTransferred} B)")
                    }
                }
            }
        }

        val lifecycleCallback = object : ConnectionLifecycleCallback() {
            override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
                client.acceptConnection(endpointId, payloadCallback)
            }

            override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
                if (result.status.isSuccess) {
                    connectedNearbyEndpoints.add(endpointId)
                    _proximityState.update {
                        it.copy(lastTransferMessage = "Connected via Nearby to $endpointId")
                    }
                }
            }

            override fun onDisconnected(endpointId: String) {
                connectedNearbyEndpoints.remove(endpointId)
            }
        }

        val advOptions = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        client.startAdvertising(endpointName, NEARBY_SERVICE_ID, lifecycleCallback, advOptions)
            .addOnSuccessListener { _proximityState.update { it.copy(nearbyAdvertising = true) } }
            .addOnFailureListener { e -> Log.w(TAG, "Nearby advertise failed: ${e.message}") }

        val discOptions = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        client.startDiscovery(
            NEARBY_SERVICE_ID,
            object : EndpointDiscoveryCallback() {
                override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
                    addOrUpdatePeer(
                        DiscoveredPeer(
                            id = "nearby_$endpointId",
                            name = info.endpointName,
                            host = endpointId,
                            port = 8421,
                            serverCode = info.endpointName.takeLast(7),
                            transport = "NEARBY"
                        )
                    )
                    client.requestConnection(endpointName, endpointId, lifecycleCallback)
                }
                override fun onEndpointLost(endpointId: String) {}
            },
            discOptions
        )
            .addOnSuccessListener { _proximityState.update { it.copy(nearbyDiscovering = true) } }
            .addOnFailureListener { e -> Log.w(TAG, "Nearby discovery failed: ${e.message}") }
    }

    fun stopNearbyRadar() {
        nearbyClient?.stopAdvertising()
        nearbyClient?.stopDiscovery()
        nearbyClient?.stopAllEndpoints()
        connectedNearbyEndpoints.clear()
        _proximityState.update { it.copy(nearbyAdvertising = false, nearbyDiscovering = false) }
    }

    fun sendCredentialsOverNearby(serverCode: String, host: String, port: Int) {
        val client = nearbyClient ?: return
        if (connectedNearbyEndpoints.isEmpty()) {
            _proximityState.update { it.copy(lastTransferMessage = "No active Nearby peer connected yet.") }
            return
        }
        val json = JSONObject().apply {
            put("serverCode", serverCode)
            put("host", host)
            put("port", port)
            put("name", Build.MODEL)
        }.toString()
        val payload = Payload.fromBytes(json.toByteArray(Charsets.UTF_8))
        client.sendPayload(connectedNearbyEndpoints.toList(), payload)
        _proximityState.update { it.copy(lastTransferMessage = "Shared server credentials to ${connectedNearbyEndpoints.size} Nearby peer(s)") }
    }

    fun sendFileOverNearby(context: Context, uri: Uri, fileName: String) {
        val client = nearbyClient ?: return
        if (connectedNearbyEndpoints.isEmpty()) {
            _proximityState.update { it.copy(lastTransferMessage = "Connect to a Nearby peer first.") }
            return
        }
        runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return
            val payload = Payload.fromFile(pfd)
            client.sendPayload(connectedNearbyEndpoints.toList(), payload)
            _proximityState.update { it.copy(lastTransferMessage = "Sending $fileName over Nearby...") }
        }.onFailure {
            _proximityState.update { it.copy(lastTransferMessage = "Nearby file send error") }
        }
    }

    // Wi-Fi Direct (P2P)
    @SuppressLint("MissingPermission")
    fun startWifiDirectDiscovery(context: Context) {
        val mgr = context.applicationContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager ?: return
        wifiP2pManager = mgr
        val channel = mgr.initialize(context.applicationContext, Looper.getMainLooper(), null)
        wifiP2pChannel = channel

        if (wifiP2pReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                @SuppressLint("MissingPermission")
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action == WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION) {
                        mgr.requestPeers(channel) { peers ->
                            peers.deviceList.forEach { dev: WifiP2pDevice ->
                                addOrUpdatePeer(
                                    DiscoveredPeer(
                                        id = "p2p_${dev.deviceAddress}",
                                        name = dev.deviceName.ifBlank { "Wi-Fi Direct Device" },
                                        host = dev.deviceAddress,
                                        port = 8421,
                                        serverCode = "P2P",
                                        transport = "WIFI_DIRECT"
                                    )
                                )
                            }
                        }
                    }
                }
            }
            wifiP2pReceiver = receiver
            context.applicationContext.registerReceiver(
                receiver,
                IntentFilter(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            )
        }

        mgr.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _proximityState.update { it.copy(wifiDirectActive = true) }
            }
            override fun onFailure(reason: Int) {
                _proximityState.update { it.copy(wifiDirectActive = false) }
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun connectWifiDirectPeer(deviceAddress: String) {
        val mgr = wifiP2pManager ?: return
        val channel = wifiP2pChannel ?: return
        val config = WifiP2pConfig().apply { this.deviceAddress = deviceAddress }
        mgr.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _proximityState.update { it.copy(lastTransferMessage = "Wi-Fi Direct connecting to $deviceAddress") }
            }
            override fun onFailure(reason: Int) {
                _proximityState.update { it.copy(lastTransferMessage = "Wi-Fi Direct connect failed ($reason)") }
            }
        })
    }

    // NFC NDEF Tap-to-Connect & Tap-to-Share
    fun refreshNfcStatus(context: Context) {
        val adapter = NfcAdapter.getDefaultAdapter(context)
        _proximityState.update {
            it.copy(
                nfcSupported = adapter != null,
                nfcEnabled = adapter?.isEnabled == true
            )
        }
    }

    fun createNdefConnectPayload(serverCode: String, host: String, port: Int, pinHint: String = ""): NdefMessage {
        val json = JSONObject().apply {
            put("serverCode", serverCode)
            put("host", host)
            put("port", port)
            if (pinHint.isNotBlank()) put("pin", pinHint)
        }.toString()
        val mimeRecord = NdefRecord.createMime(NFC_MIME_TYPE, json.toByteArray(Charsets.UTF_8))
        return NdefMessage(arrayOf(mimeRecord))
    }

    fun parseNfcIntent(intent: Intent?): DiscoveredPeer? {
        if (intent == null) return null
        val rawMsgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        } ?: return null

        val msg = rawMsgs.firstOrNull() as? NdefMessage ?: return null
        val payload = msg.records.firstOrNull()?.payload?.toString(Charsets.UTF_8) ?: return null
        return parseConnectPayloadString(payload, "NFC")
    }

    fun parseConnectPayloadString(raw: String, transport: String = "QR"): DiscoveredPeer? {
        val trimmed = raw.trim()
        return runCatching {
            if (trimmed.startsWith("{")) {
                val json = JSONObject(trimmed)
                val host = json.getString("host")
                val port = json.optInt("port", 8421)
                val code = json.optString("serverCode", "PEER")
                DiscoveredPeer(
                    id = "${transport.lowercase()}_${host}_$port",
                    name = "PocketCloud $code",
                    host = host,
                    port = port,
                    serverCode = code,
                    transport = transport
                )
            } else if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                val uri = Uri.parse(trimmed)
                val host = uri.host ?: return null
                val port = if (uri.port > 0) uri.port else 8421
                val code = uri.getQueryParameter("code") ?: "LAN"
                DiscoveredPeer(
                    id = "${transport.lowercase()}_${host}_$port",
                    name = "PocketCloud $code",
                    host = host,
                    port = port,
                    serverCode = code,
                    transport = transport
                )
            } else {
                val parts = trimmed.split(":")
                val host = parts.getOrNull(0).orEmpty()
                val port = parts.getOrNull(1)?.toIntOrNull() ?: 8421
                if (host.isBlank()) return null
                DiscoveredPeer(
                    id = "${transport.lowercase()}_${host}_$port",
                    name = host,
                    host = host,
                    port = port,
                    serverCode = "MANUAL",
                    transport = transport
                )
            }
        }.getOrNull()
    }

    // Remote WebSocket Relay Tunnel Client
    fun connectRelayTunnel(relayUrl: String, serverCode: String, localBaseUrl: String) {
        relaySocket?.close(1000, "Reconnect")
        if (relayUrl.isBlank()) return
        val request = runCatching { Request.Builder().url(relayUrl).build() }.getOrElse {
            _proximityState.update { it.copy(relayConnected = false, relayStatus = "Invalid Relay URL") }
            return
        }
        _proximityState.update { it.copy(relayStatus = "Connecting tunnel...") }
        relaySocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val reg = JSONObject().apply {
                    put("type", "REGISTER_NODE")
                    put("serverCode", serverCode)
                    put("localUrl", localBaseUrl)
                }.toString()
                webSocket.send(reg)
                _proximityState.update { it.copy(relayConnected = true, relayStatus = "Tunnel Active ($serverCode)") }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _proximityState.update {
                    it.copy(
                        relayConnected = false,
                        relayStatus = "Relay offline (LAN/Firestore active)"
                    )
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _proximityState.update { it.copy(relayConnected = false, relayStatus = "Standby") }
            }
        })
    }

    fun generateQrBitmap(content: String, sizePx: Int = 512): ImageBitmap? {
        return runCatching {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }
            }
            bmp.asImageBitmap()
        }.getOrNull()
    }

    private fun addOrUpdatePeer(peer: DiscoveredPeer) {
        _proximityState.update { state ->
            val updated = (listOf(peer) + state.discoveredPeers.filterNot { it.id == peer.id }).take(30)
            state.copy(discoveredPeers = updated)
        }
    }
}
