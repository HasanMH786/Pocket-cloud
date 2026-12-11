package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.GeminiMediaAndDiagnosticsService
import com.example.data.cloud.FirebaseHubRepository
import com.example.data.cloud.HubPost
import com.example.data.cloud.LinkedNode
import com.example.data.cloud.NetworkNode
import com.example.data.cloud.WatchProgress
import com.example.data.local.LockedEntryEntity
import com.example.data.local.MovieEntity
import com.example.data.local.PocketCloudDatabase
import com.example.data.local.PocketCloudSettings
import com.example.data.local.SavedPeerEntity
import com.example.data.local.ServerLogEntity
import com.example.data.local.SharedFolderEntity
import com.example.data.local.TrackEntity
import com.example.data.local.UserPreferencesRepository
import com.example.media.MediaScanner
import com.example.network.ConnectionManager
import com.example.network.DiscoveredPeer
import com.example.network.ProximityState
import com.example.server.SecurityLockManager
import com.example.server.ServerEngineService
import com.example.server.ServerRuntimeState
import com.example.server.ServerStateHolder
import com.example.ui.theme.ThemeMode
import com.example.updater.UpdateInfo
import com.example.updater.UpdaterManager
import com.example.updater.UpdaterUiState
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface CloudUiState<out T> {
    data object Loading : CloudUiState<Nothing>
    data class Success<T>(val data: T) : CloudUiState<T>
    data class Error(val message: String) : CloudUiState<Nothing>
}

sealed interface AiDiagnosticState {
    data object Idle : AiDiagnosticState
    data object Thinking : AiDiagnosticState
    data class Streaming(val text: String) : AiDiagnosticState
    data class Complete(val text: String) : AiDiagnosticState
    data class Error(val message: String) : AiDiagnosticState
}

class PocketCloudViewModel(
    private val appContext: Context,
    private val hubRepository: FirebaseHubRepository,
    private val currentUserId: String
) : ViewModel() {

    private val localDb = PocketCloudDatabase.getInstance(appContext).dao()
    private val prefsRepo = UserPreferencesRepository(appContext)
    private val geminiService = GeminiMediaAndDiagnosticsService()
    private val mediaScanner = MediaScanner(appContext, geminiService)
    private val updaterManager = UpdaterManager(appContext)

    val settings: StateFlow<PocketCloudSettings> = prefsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), PocketCloudSettings())

    val serverState: StateFlow<ServerRuntimeState> = ServerStateHolder.state
    val proximityState: StateFlow<ProximityState> = ConnectionManager.proximityState
    val updaterState: StateFlow<UpdaterUiState> = updaterManager.state

    // Room local reactive streams
    val movies: StateFlow<List<MovieEntity>> = localDb.observeMovies()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val tracks: StateFlow<List<TrackEntity>> = localDb.observeTracks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val sharedFolders: StateFlow<List<SharedFolderEntity>> = localDb.observeSharedFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val lockedEntries: StateFlow<List<LockedEntryEntity>> = localDb.observeLockedEntries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val savedPeers: StateFlow<List<SavedPeerEntity>> = localDb.observeSavedPeers()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val localLogs: StateFlow<List<ServerLogEntity>> = localDb.observeServerLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // Firestore cloud reactive streams (Two-tier error unwrapping)
    val hubNodes: StateFlow<CloudUiState<List<NetworkNode>>> =
        hubRepository.observeHubNodes(currentUserId)
            .map<List<NetworkNode>, CloudUiState<List<NetworkNode>>> { CloudUiState.Success(it) }
            .catch { err -> emit(unwrapFirestoreError(err, "Failed to sync Network Hub")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    val linkedNodes: StateFlow<CloudUiState<List<LinkedNode>>> =
        hubRepository.observeLinkedNodes(currentUserId)
            .map<List<LinkedNode>, CloudUiState<List<LinkedNode>>> { CloudUiState.Success(it) }
            .catch { err -> emit(unwrapFirestoreError(err, "Failed to sync linked peers")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    val hubPosts: StateFlow<CloudUiState<List<HubPost>>> =
        hubRepository.observeHubPosts(currentUserId)
            .map<List<HubPost>, CloudUiState<List<HubPost>>> { CloudUiState.Success(it) }
            .catch { err -> emit(unwrapFirestoreError(err, "Failed to sync hub feed")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    val watchProgress: StateFlow<CloudUiState<List<WatchProgress>>> =
        hubRepository.observeWatchProgress(currentUserId)
            .map<List<WatchProgress>, CloudUiState<List<WatchProgress>>> { CloudUiState.Success(it) }
            .catch { err -> emit(unwrapFirestoreError(err, "Failed to sync playback")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    private val _isScanningMedia = MutableStateFlow(false)
    val isScanningMedia: StateFlow<Boolean> = _isScanningMedia.asStateFlow()

    private val _unlockedVaultTargets = MutableStateFlow<Set<String>>(emptySet())
    val unlockedVaultTargets: StateFlow<Set<String>> = _unlockedVaultTargets.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _aiDiagnosticState = MutableStateFlow<AiDiagnosticState>(AiDiagnosticState.Idle)
    val aiDiagnosticState: StateFlow<AiDiagnosticState> = _aiDiagnosticState.asStateFlow()

    private val _activeAudioTrack = MutableStateFlow<TrackEntity?>(null)
    val activeAudioTrack: StateFlow<TrackEntity?> = _activeAudioTrack.asStateFlow()

    init {
        viewModelScope.launch {
            val code = prefsRepo.ensureServerCode()
            val user = Firebase.auth.currentUser
            hubRepository.upsertUserProfile(
                displayName = user?.displayName ?: "PocketCloud Host",
                photoUrl = user?.photoUrl?.toString(),
                defaultServerCode = code
            )
            ConnectionManager.refreshNfcStatus(appContext)
        }
        viewModelScope.launch {
            serverState.collect { rt ->
                if (rt.running) {
                    val s = prefsRepo.settingsFlow.first()
                    val count = localDb.getSharedFoldersOnce().sumOf { it.itemCount }
                    hubRepository.publishNodeStatus(
                        serverCode = rt.serverCode,
                        localIp = rt.localIp,
                        port = rt.port,
                        relayUrl = s.relayUrl,
                        online = true,
                        batteryPct = rt.batteryPct,
                        thermalStatus = rt.thermalStatus,
                        sharedCount = count
                    )
                }
            }
        }
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun toggleServer(enable: Boolean) {
        viewModelScope.launch {
            if (enable) {
                val s = prefsRepo.settingsFlow.first()
                val code = prefsRepo.ensureServerCode()
                ServerEngineService.start(appContext)
                ConnectionManager.connectRelayTunnel(s.relayUrl, code, "http://${ConnectionManager.getLocalIpAddress()}:${s.serverPort}")
                localDb.insertLog(ServerLogEntity(eventType = "HOST_ON", actor = "Host", detail = "Started Ktor CIO server ($code)"))
            } else {
                ServerEngineService.stop(appContext)
                val s = prefsRepo.settingsFlow.first()
                val code = prefsRepo.ensureServerCode()
                hubRepository.publishNodeStatus(
                    serverCode = code,
                    localIp = ConnectionManager.getLocalIpAddress(),
                    port = s.serverPort,
                    relayUrl = s.relayUrl,
                    online = false,
                    batteryPct = serverState.value.batteryPct,
                    thermalStatus = serverState.value.thermalStatus,
                    sharedCount = sharedFolders.value.sumOf { it.itemCount }
                )
            }
        }
    }

    fun onFolderSelected(uri: Uri, category: String) {
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }.onFailure {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        viewModelScope.launch {
            _isScanningMedia.value = true
            try {
                val count = mediaScanner.scanFolder(uri, category)
                localDb.insertLog(
                    ServerLogEntity(
                        eventType = "MEDIA_SCAN",
                        actor = "Scanner",
                        detail = "Indexed $count items in $category folder"
                    )
                )
                _statusBanner.value = "Indexed $count items in $category"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _statusBanner.value = "Scan error: ${e.localizedMessage}"
            } finally {
                _isScanningMedia.value = false
            }
        }
    }

    fun joinByServerCodeOrHost(input: String) {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            // Check if it looks like an IP/host:port or a Server Code (e.g. PC-8421)
            val isIpOrUrl = trimmed.contains('.') || trimmed.contains(':') || trimmed.startsWith("http")
            if (isIpOrUrl) {
                val peer = ConnectionManager.parseConnectPayloadString(trimmed, "LAN")
                if (peer != null) {
                    saveConnectedPeer(peer)
                    _statusBanner.value = "Linked node ${peer.host}:${peer.port}"
                } else {
                    _statusBanner.value = "Invalid host or IP format."
                }
            } else {
                val res = hubRepository.resolveServerCode(trimmed.uppercase())
                res.onSuccess { entry ->
                    if (entry != null) {
                        val peer = DiscoveredPeer(
                            id = "code_${entry.serverCode}",
                            name = "${entry.ownerName} (${entry.deviceName})",
                            host = entry.localIp,
                            port = entry.port.toInt(),
                            serverCode = entry.serverCode,
                            transport = if (entry.online) "RELAY" else "LAN"
                        )
                        saveConnectedPeer(peer)
                        _statusBanner.value = "Resolved ${entry.serverCode} -> ${entry.localIp}:${entry.port}"
                    } else {
                        _statusBanner.value = "No active node found for code ${trimmed.uppercase()}"
                    }
                }.onFailure { e ->
                    _statusBanner.value = e.localizedMessage ?: "Lookup failed"
                }
            }
        }
    }

    fun onQrOrNfcDecoded(raw: String) {
        val peer = ConnectionManager.parseConnectPayloadString(raw, "QR")
        if (peer != null) {
            saveConnectedPeer(peer)
            _statusBanner.value = "Connected via QR/NFC to ${peer.name}"
        } else {
            _statusBanner.value = "Unrecognized QR/NDEF payload"
        }
    }

    fun saveConnectedPeer(peer: DiscoveredPeer) {
        viewModelScope.launch {
            localDb.upsertPeer(
                SavedPeerEntity(
                    peerId = peer.id,
                    name = peer.name,
                    host = peer.host,
                    port = peer.port,
                    serverCode = peer.serverCode,
                    transport = peer.transport
                )
            )
            hubRepository.saveLinkedNode(
                nodeId = peer.id,
                serverCode = peer.serverCode,
                displayName = peer.name,
                host = peer.host,
                port = peer.port,
                relayUrl = settings.value.relayUrl,
                transport = peer.transport
            )
            localDb.insertLog(
                ServerLogEntity(
                    eventType = "PEER_LINKED",
                    actor = peer.transport,
                    detail = "Linked ${peer.name} (${peer.host}:${peer.port})"
                )
            )
        }
    }

    fun startProximityDiscovery() {
        val code = settings.value.serverCode.ifBlank { "PC-HOST" }
        ConnectionManager.startLanDiscovery(appContext)
        ConnectionManager.startNearbyRadar(appContext, "PocketCloud-$code")
        ConnectionManager.startWifiDirectDiscovery(appContext)
        _statusBanner.value = "Scanning mDNS, Nearby & Wi-Fi Direct..."
    }

    fun stopProximityDiscovery() {
        ConnectionManager.stopLanDiscovery()
        ConnectionManager.stopNearbyRadar()
    }

    fun shareCredentialsToNearby() {
        val s = serverState.value
        ConnectionManager.sendCredentialsOverNearby(s.serverCode, s.localIp, s.port)
    }

    fun shareFileToNearby(uri: Uri, name: String) {
        ConnectionManager.sendFileOverNearby(appContext, uri, name)
    }

    fun lockFolderOrFile(targetUri: String, displayName: String, lockType: String, secret: String) {
        viewModelScope.launch {
            val salt = SecurityLockManager.generateSalt()
            val hash = SecurityLockManager.hashSecret(secret.ifBlank { settings.value.adminPin }, salt)
            localDb.upsertLockedEntry(
                LockedEntryEntity(
                    targetUri = targetUri,
                    displayName = displayName,
                    lockType = lockType,
                    salt = salt,
                    secretHash = hash,
                    hiddenFromGuests = true
                )
            )
            _unlockedVaultTargets.update { it - targetUri }
            localDb.insertLog(ServerLogEntity(eventType = "VAULT_LOCK", actor = "Host", detail = "Locked $displayName ($lockType)"))
            _statusBanner.value = "Locked $displayName"
        }
    }

    fun unlockTargetWithSecret(entry: LockedEntryEntity, secret: String): Boolean {
        val ok = SecurityLockManager.verifySecret(secret, entry.salt, entry.secretHash) ||
            secret == settings.value.adminPin
        if (ok) {
            _unlockedVaultTargets.update { it + entry.targetUri }
            viewModelScope.launch {
                localDb.insertLog(ServerLogEntity(eventType = "VAULT_UNLOCK", actor = "Host", detail = "Unlocked ${entry.displayName}"))
            }
        }
        return ok
    }

    fun markTargetUnlockedByBiometric(targetUri: String, displayName: String) {
        _unlockedVaultTargets.update { it + targetUri }
        viewModelScope.launch {
            localDb.insertLog(ServerLogEntity(eventType = "BIOMETRIC_UNLOCK", actor = "Host", detail = "Biometric unlocked $displayName"))
        }
    }

    fun removeLock(targetUri: String) {
        viewModelScope.launch {
            localDb.deleteLockedEntry(targetUri)
            _unlockedVaultTargets.update { it - targetUri }
        }
    }

    fun saveWatchPosition(movie: MovieEntity, positionMs: Long, durationMs: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            localDb.updateWatchPosition(movie.id, positionMs)
            hubRepository.syncWatchProgress(movie.id, movie.title, positionMs, durationMs)
        }
    }

    fun setActiveAudioTrack(track: TrackEntity) {
        _activeAudioTrack.value = track
    }

    fun assignTrackPlaylist(trackId: String, playlist: String) {
        viewModelScope.launch {
            localDb.assignTrackPlaylist(trackId, playlist)
            _statusBanner.value = "Added track to $playlist"
        }
    }

    fun postToHubFeed(message: String, attachServerCode: Boolean, attachedFileName: String?) {
        viewModelScope.launch {
            val code = if (attachServerCode) settings.value.serverCode else null
            val res = hubRepository.createHubPost(message, code, attachedFileName)
            res.onSuccess {
                _statusBanner.value = "Posted update to Hub feed"
            }.onFailure { e ->
                _statusBanner.value = e.localizedMessage ?: "Failed to post update"
            }
        }
    }

    fun askAiArchitect(question: String) {
        if (question.isBlank()) return
        viewModelScope.launch {
            _aiDiagnosticState.value = AiDiagnosticState.Thinking
            try {
                val rt = serverState.value
                val contextPrompt = buildString {
                    appendLine("Current PocketCloud Node Telemetry:")
                    appendLine("- Server running: ${rt.running}, IP: ${rt.localIp}:${rt.port}, Code: ${rt.serverCode}")
                    appendLine("- Battery: ${rt.batteryPct}% (charging=${rt.charging}), Thermal: ${rt.thermalStatus}")
                    appendLine("- Free Storage: ${rt.freeStorageLabel}, Active WebSocket clients: ${rt.activeWsClients}")
                    appendLine("- Movies indexed: ${movies.value.size}, Music tracks: ${tracks.value.size}, Shared folders: ${sharedFolders.value.size}")
                    appendLine()
                    appendLine("User Query: $question")
                }
                var lastText = ""
                geminiService.streamDeepArchitectureDiagnostic(contextPrompt).collect { partial ->
                    lastText = partial
                    _aiDiagnosticState.value = AiDiagnosticState.Streaming(partial)
                }
                if (lastText.isNotBlank()) {
                    _aiDiagnosticState.value = AiDiagnosticState.Complete(lastText)
                } else {
                    _aiDiagnosticState.value = AiDiagnosticState.Error("AI Architect returned an empty response.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI Architect query failed", e)
                _aiDiagnosticState.value = AiDiagnosticState.Error(e.localizedMessage ?: "AI diagnostics failed.")
            }
        }
    }

    fun checkUpdates() {
        viewModelScope.launch {
            updaterManager.checkForUpdates(settings.value.updateManifestUrl)
        }
    }

    fun installUpdate(info: UpdateInfo) {
        viewModelScope.launch {
            updaterManager.downloadAndInstall(info)
        }
    }

    fun updateThemeMode(mode: ThemeMode) { viewModelScope.launch { prefsRepo.setThemeMode(mode) } }
    fun updateServerPort(port: Int) { viewModelScope.launch { prefsRepo.setServerPort(port) } }
    fun updateAdminPin(pin: String) { viewModelScope.launch { prefsRepo.setAdminPin(pin) } }
    fun updateGuestReadOnly(enabled: Boolean) { viewModelScope.launch { prefsRepo.setGuestReadOnly(enabled) } }
    fun updateRelayUrl(url: String) { viewModelScope.launch { prefsRepo.setRelayUrl(url) } }
    fun updateManifestUrl(url: String) { viewModelScope.launch { prefsRepo.setUpdateManifestUrl(url) } }
    fun updateBiometricLock(enabled: Boolean) { viewModelScope.launch { prefsRepo.setBiometricLock(enabled) } }

    private fun unwrapFirestoreError(error: Throwable, fallback: String): CloudUiState.Error {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val root = firestoreError ?: error
        Log.w(TAG, fallback, root)
        return CloudUiState.Error(root.message ?: fallback)
    }

    companion object {
        private const val TAG = "PocketCloudVM"
    }
}
