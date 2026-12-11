package com.example.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import com.example.MainActivity
import com.example.R
import com.example.data.local.PocketCloudDatabase
import com.example.data.local.ServerLogEntity
import com.example.data.local.UserPreferencesRepository
import com.example.network.ConnectionManager
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.http.defaultForFileExtension
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.utils.io.jvm.javaio.toInputStream
import io.ktor.utils.io.writeFully
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class LoginRequest(val serverCode: String = "", val pin: String = "", val guest: Boolean = false)

@Serializable
data class LoginResponse(val token: String, val role: String)

@Serializable
data class UnlockRequest(val pin: String = "")

@Serializable
data class UnlockResponse(val unlockToken: String)

@Serializable
data class HubSummaryDto(
    val serverCode: String,
    val role: String,
    val batteryPct: Int,
    val thermalStatus: String,
    val activeClients: Int,
    val freeStorageLabel: String
)

@Serializable
data class PublicHubDto(val serverCode: String, val deviceName: String)

@Serializable
data class PortalMovieDto(
    val id: String,
    val title: String,
    val year: String,
    val posterUrl: String,
    val backdropUrl: String,
    val genres: String,
    val rating: String,
    val synopsis: String
)

@Serializable
data class PortalTrackDto(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long
)

@Serializable
data class PortalFileDto(
    val id: String,
    val name: String,
    val folderName: String,
    val sizeLabel: String,
    val mimeType: String,
    val locked: Boolean
)

@Serializable
data class PortalLogDto(
    val eventType: String,
    val detail: String,
    val timeLabel: String
)

@Serializable
data class UpdaterManifestDto(
    val versionCode: Int,
    val versionName: String,
    val changelog: String,
    val apkUrl: String
)

class ServerEngineService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var telemetryJob: Job? = null
    private val uriRegistry = ConcurrentHashMap<String, RegisteredFile>()

    data class RegisteredFile(
        val id: String,
        val uri: Uri,
        val name: String,
        val folderUri: String,
        val folderName: String,
        val mimeType: String,
        val sizeBytes: Long
    )

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            ServerStateHolder.updateState { it.copy(batteryPct = pct, charging = charging) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServerAndSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification("Starting PocketCloud server..."))
        if (server == null) {
            startEmbeddedServer()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
        stopServerInternal()
        serviceScope.cancel()
    }

    private fun stopServerAndSelf() {
        stopServerInternal()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopServerInternal() {
        telemetryJob?.cancel()
        try {
            server?.stop(500, 1500)
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping Ktor server", e)
        }
        server = null
        ConnectionManager.unregisterNsd(this)
        releaseLocks()
        ServerStateHolder.updateState { it.copy(running = false, bandwidthKbps = 0L) }
        logEvent("SERVER_STOP", "Host", "Embedded Ktor server stopped")
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketCloud:ServerWakeLock")
                .apply { acquire(12 * 60 * 60 * 1000L) }
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (wifiLock == null) {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "PocketCloud:ServerWifiLock")
                .apply { acquire() }
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        wifiLock = null
    }

    private fun startEmbeddedServer() {
        serviceScope.launch {
            try {
                acquireLocks()
                val prefs = UserPreferencesRepository(applicationContext)
                val settings = prefs.settingsFlow.first()
                val code = prefs.ensureServerCode()
                val port = settings.serverPort
                val ip = ConnectionManager.getLocalIpAddress()

                val db = PocketCloudDatabase.getInstance(applicationContext).dao()

                val engine = embeddedServer(CIO, host = "0.0.0.0", port = port) {
                    install(PartialContent)
                    install(ContentNegotiation) {
                        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
                    }
                    install(CORS) {
                        anyHost()
                        allowHeader(HttpHeaders.ContentType)
                        allowHeader(HttpHeaders.Authorization)
                        allowHeader("X-PocketCloud-Unlock")
                        allowMethod(HttpMethod.Get)
                        allowMethod(HttpMethod.Post)
                    }
                    install(WebSockets)

                    routing {
                        get("/") {
                            val html = runCatching {
                                assets.open("web_portal/index.html").bufferedReader().use { it.readText() }
                            }.getOrElse { "<h1>PocketCloud Portal</h1>" }
                            call.respondText(html, ContentType.Text.Html)
                        }

                        get("/api/hub/public") {
                            call.respond(PublicHubDto(serverCode = code, deviceName = Build.MODEL))
                        }

                        post("/api/auth/login") {
                            val req = call.receive<LoginRequest>()
                            val currentSettings = prefs.settingsFlow.first()
                            val activeCode = currentSettings.serverCode.ifBlank { code }
                            if (req.serverCode.isNotBlank() &&
                                !req.serverCode.equals(activeCode, ignoreCase = true)
                            ) {
                                call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Invalid Server Code"))
                                return@post
                            }
                            if (req.guest) {
                                if (!currentSettings.guestReadOnlyEnabled) {
                                    call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Guest mode disabled"))
                                    return@post
                                }
                                val session = SecurityLockManager.createPortalSession(PortalRole.GUEST)
                                logEvent("WEB_LOGIN", "Guest", "Browser joined in Read-Only Guest Mode")
                                call.respond(LoginResponse(token = session.token, role = "GUEST"))
                                return@post
                            }

                            if (req.pin == currentSettings.adminPin) {
                                val session = SecurityLockManager.createPortalSession(PortalRole.ADMIN)
                                logEvent("WEB_LOGIN", "Admin", "Browser authenticated as Admin")
                                call.respond(LoginResponse(token = session.token, role = "ADMIN"))
                            } else {
                                logEvent("AUTH_DENIED", "Browser", "Failed PIN login attempt")
                                call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Incorrect PIN"))
                            }
                        }

                        get("/api/hub/summary") {
                            val session = call.requireSession() ?: return@get
                            val s = ServerStateHolder.state.value
                            call.respond(
                                HubSummaryDto(
                                    serverCode = s.serverCode,
                                    role = session.role.name,
                                    batteryPct = s.batteryPct,
                                    thermalStatus = s.thermalStatus,
                                    activeClients = s.activeWsClients,
                                    freeStorageLabel = s.freeStorageLabel
                                )
                            )
                        }

                        get("/api/movies") {
                            val session = call.requireSession() ?: return@get
                            val unlocked = session.role == PortalRole.ADMIN || call.hasValidUnlock()
                            val lockedUris = db.getLockedEntriesOnce().map { it.targetUri }.toSet()
                            val movies = db.getAllMoviesOnce()
                                .filter { unlocked || !lockedUris.contains(it.folderUri) }
                                .map { m ->
                                    uriRegistry[m.id] = RegisteredFile(
                                        id = m.id,
                                        uri = Uri.parse(m.uriString),
                                        name = m.fileName,
                                        folderUri = m.folderUri,
                                        folderName = "Movies",
                                        mimeType = guessMimeType(m.fileName),
                                        sizeBytes = m.sizeBytes
                                    )
                                    PortalMovieDto(
                                        id = m.id,
                                        title = m.title,
                                        year = m.year,
                                        posterUrl = m.posterUrl,
                                        backdropUrl = m.backdropUrl,
                                        genres = m.genres,
                                        rating = m.rating,
                                        synopsis = m.synopsis
                                    )
                                }
                            call.respond(movies)
                        }

                        get("/api/music") {
                            val session = call.requireSession() ?: return@get
                            val unlocked = session.role == PortalRole.ADMIN || call.hasValidUnlock()
                            val lockedUris = db.getLockedEntriesOnce().map { it.targetUri }.toSet()
                            val tracks = db.getAllTracksOnce()
                                .filter { unlocked || !lockedUris.contains(it.folderUri) }
                                .map { t ->
                                    uriRegistry[t.id] = RegisteredFile(
                                        id = t.id,
                                        uri = Uri.parse(t.uriString),
                                        name = t.fileName,
                                        folderUri = t.folderUri,
                                        folderName = t.folderName,
                                        mimeType = guessMimeType(t.fileName),
                                        sizeBytes = t.sizeBytes
                                    )
                                    PortalTrackDto(
                                        id = t.id,
                                        title = t.title,
                                        artist = t.artist,
                                        album = t.album,
                                        durationMs = t.durationMs
                                    )
                                }
                            call.respond(tracks)
                        }

                        get("/api/files") {
                            val session = call.requireSession() ?: return@get
                            val unlocked = session.role == PortalRole.ADMIN || call.hasValidUnlock()
                            val lockedEntries = db.getLockedEntriesOnce().associateBy { it.targetUri }
                            val folders = db.getSharedFoldersOnce()
                            val result = mutableListOf<PortalFileDto>()
                            for (folder in folders) {
                                val isFolderLocked = lockedEntries.containsKey(folder.uriString)
                                if (isFolderLocked && !unlocked) continue
                                val tree = runCatching {
                                    DocumentFile.fromTreeUri(applicationContext, Uri.parse(folder.uriString))
                                }.getOrNull() ?: continue
                                tree.listFiles().filter { it.isFile }.take(120).forEach { doc ->
                                    val docUri = doc.uri.toString()
                                    val isFileLocked = isFolderLocked || lockedEntries.containsKey(docUri)
                                    if (isFileLocked && !unlocked) return@forEach
                                    val id = docUri.hashCode().toUInt().toString(16)
                                    val name = doc.name ?: "file"
                                    val mime = doc.type ?: guessMimeType(name)
                                    val size = doc.length()
                                    uriRegistry[id] = RegisteredFile(
                                        id = id,
                                        uri = doc.uri,
                                        name = name,
                                        folderUri = folder.uriString,
                                        folderName = folder.displayName,
                                        mimeType = mime,
                                        sizeBytes = size
                                    )
                                    result.add(
                                        PortalFileDto(
                                            id = id,
                                            name = name,
                                            folderName = folder.displayName,
                                            sizeLabel = formatByteSize(size),
                                            mimeType = mime,
                                            locked = isFileLocked
                                        )
                                    )
                                }
                            }
                            call.respond(result)
                        }

                        post("/api/vault/unlock") {
                            call.requireSession() ?: return@post
                            val req = call.receive<UnlockRequest>()
                            val currentSettings = prefs.settingsFlow.first()
                            val locked = db.getLockedEntriesOnce()
                            val match = req.pin == currentSettings.adminPin || locked.any {
                                SecurityLockManager.verifySecret(req.pin, it.salt, it.secretHash)
                            }
                            if (match) {
                                val unlockToken = SecurityLockManager.createUnlockToken()
                                logEvent("VAULT_UNLOCK", "Portal", "Unlocked private vault folders")
                                call.respond(UnlockResponse(unlockToken))
                            } else {
                                call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Invalid vault PIN"))
                            }
                        }

                        get("/api/stream/{id}") {
                            val session = call.requireSession() ?: return@get
                            val id = call.parameters["id"].orEmpty()
                            val file = resolveRegisteredFile(id) ?: run {
                                call.respond(HttpStatusCode.NotFound, "Media item not found")
                                return@get
                            }
                            val lockedSet = db.getLockedEntriesOnce().map { it.targetUri }.toSet()
                            val unlocked = session.role == PortalRole.ADMIN || call.hasValidUnlock()
                            if ((lockedSet.contains(file.folderUri) || lockedSet.contains(file.uri.toString())) && !unlocked) {
                                call.respond(HttpStatusCode.Forbidden, "Item is locked")
                                return@get
                            }
                            streamSafFileWithByteRange(call, file)
                        }

                        get("/api/download/{id}") {
                            val session = call.requireSession() ?: return@get
                            val id = call.parameters["id"].orEmpty()
                            val file = resolveRegisteredFile(id) ?: run {
                                call.respond(HttpStatusCode.NotFound, "File not found")
                                return@get
                            }
                            val lockedSet = db.getLockedEntriesOnce().map { it.targetUri }.toSet()
                            val unlocked = session.role == PortalRole.ADMIN || call.hasValidUnlock()
                            if ((lockedSet.contains(file.folderUri) || lockedSet.contains(file.uri.toString())) && !unlocked) {
                                call.respond(HttpStatusCode.Forbidden, "File is locked")
                                return@get
                            }
                            call.response.header(
                                HttpHeaders.ContentDisposition,
                                ContentDisposition.Attachment.withParameter(
                                    ContentDisposition.Parameters.FileName,
                                    file.name
                                ).toString()
                            )
                            streamSafFileWithByteRange(call, file)
                        }

                        post("/api/files/upload") {
                            val session = call.requireSession() ?: return@post
                            if (session.role == PortalRole.GUEST) {
                                call.respond(HttpStatusCode.Forbidden, "Guests are read-only")
                                return@post
                            }
                            val targetFolder = db.getSharedFoldersOnce().firstOrNull { it.category == "FILES" }
                                ?: db.getSharedFoldersOnce().firstOrNull()
                            if (targetFolder == null) {
                                call.respond(HttpStatusCode.BadRequest, "No shared folder configured on host")
                                return@post
                            }
                            val tree = DocumentFile.fromTreeUri(applicationContext, Uri.parse(targetFolder.uriString))
                            if (tree == null) {
                                call.respond(HttpStatusCode.InternalServerError, "Folder unavailable")
                                return@post
                            }
                            var uploadedName = "upload.bin"
                            var uploadedBytes = 0L
                            val multipart = call.receiveMultipart()
                            multipart.forEachPart { part ->
                                if (part is PartData.FileItem) {
                                    uploadedName = part.originalFileName ?: "upload_${System.currentTimeMillis()}"
                                    val mime = part.contentType?.toString() ?: guessMimeType(uploadedName)
                                    val dest = tree.createFile(mime, uploadedName)
                                    if (dest != null) {
                                        contentResolver.openOutputStream(dest.uri)?.use { out ->
                                            part.provider().toInputStream().use { input ->
                                                uploadedBytes = input.copyTo(out)
                                            }
                                        }
                                    }
                                }
                                part.dispose()
                            }
                            ServerStateHolder.recordBytesTransferred(uploadedBytes)
                            logEvent("FILE_UPLOAD", "Web Portal", "Uploaded $uploadedName (${formatByteSize(uploadedBytes)})", uploadedBytes)
                            call.respond(mapOf("status" to "ok", "fileName" to uploadedName))
                        }

                        get("/api/logs") {
                            call.requireSession() ?: return@get
                            val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
                            val logs = db.getRecentLogsOnce().map {
                                PortalLogDto(
                                    eventType = it.eventType,
                                    detail = it.detail,
                                    timeLabel = fmt.format(Date(it.timestampMs))
                                )
                            }
                            call.respond(logs)
                        }

                        get("/api/updater/manifest.json") {
                            val s = ServerStateHolder.state.value
                            call.respond(
                                UpdaterManifestDto(
                                    versionCode = 1,
                                    versionName = "1.0.0",
                                    changelog = "PocketCloud release channel active on ${s.serverCode}",
                                    apkUrl = "${s.baseUrl}/api/updater/pocketcloud-latest.apk"
                                )
                            )
                        }

                        webSocket("/ws/activity") {
                            ServerStateHolder.incrementWsClients()
                            ServerStateHolder.emitLiveEvent("Peer WebSocket connected")
                            val eventForwarder = launch {
                                ServerStateHolder.liveEvents.collect { msg ->
                                    send(Frame.Text(msg))
                                }
                            }
                            try {
                                for (frame in incoming) {
                                    if (frame is Frame.Text) {
                                        val txt = frame.readText()
                                        if (txt == "PING") {
                                            send(Frame.Text("PONG"))
                                        } else {
                                            ServerStateHolder.emitLiveEvent("Peer: $txt")
                                        }
                                    }
                                }
                            } finally {
                                eventForwarder.cancel()
                                ServerStateHolder.decrementWsClients()
                            }
                        }
                    }
                }

                engine.start(wait = false)
                server = engine
                ConnectionManager.registerNsd(applicationContext, port, code)

                ServerStateHolder.updateState {
                    it.copy(
                        running = true,
                        localIp = ip,
                        port = port,
                        serverCode = code,
                        lastError = null
                    )
                }
                logEvent("SERVER_START", "Host", "Listening on http://$ip:$port (Code: $code)")
                updateNotification("Live • $ip:$port • Code $code")
                startTelemetryLoop()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start Ktor server", e)
                ServerStateHolder.updateState {
                    it.copy(running = false, lastError = e.localizedMessage ?: "Server failed")
                }
                stopSelf()
            }
        }
    }

    private suspend fun resolveRegisteredFile(id: String): RegisteredFile? {
        uriRegistry[id]?.let { return it }
        val dao = PocketCloudDatabase.getInstance(applicationContext).dao()
        dao.getMovieById(id)?.let { m ->
            val reg = RegisteredFile(
                id = m.id,
                uri = Uri.parse(m.uriString),
                name = m.fileName,
                folderUri = m.folderUri,
                folderName = "Movies",
                mimeType = guessMimeType(m.fileName),
                sizeBytes = m.sizeBytes
            )
            uriRegistry[id] = reg
            return reg
        }
        dao.getAllTracksOnce().firstOrNull { it.id == id }?.let { t ->
            val reg = RegisteredFile(
                id = t.id,
                uri = Uri.parse(t.uriString),
                name = t.fileName,
                folderUri = t.folderUri,
                folderName = t.folderName,
                mimeType = guessMimeType(t.fileName),
                sizeBytes = t.sizeBytes
            )
            uriRegistry[id] = reg
            return reg
        }
        return null
    }

    private suspend fun streamSafFileWithByteRange(call: ApplicationCall, file: RegisteredFile) {
        val afd = contentResolver.openAssetFileDescriptor(file.uri, "r")
        if (afd == null) {
            call.respond(HttpStatusCode.NotFound, "Cannot open file stream")
            return
        }
        afd.use { descriptor ->
            val totalLength = if (descriptor.length > 0) descriptor.length else file.sizeBytes
            val rangeHeader = call.request.header(HttpHeaders.Range)
            var start = 0L
            var end = (totalLength - 1L).coerceAtLeast(0L)
            var isPartial = false

            if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=") && totalLength > 0) {
                val spec = rangeHeader.removePrefix("bytes=").split("-")
                val parsedStart = spec.getOrNull(0)?.toLongOrNull() ?: 0L
                val parsedEnd = spec.getOrNull(1)?.toLongOrNull() ?: end
                start = parsedStart.coerceIn(0L, end)
                end = parsedEnd.coerceIn(start, end)
                isPartial = true
            }

            val contentLength = if (totalLength > 0) (end - start + 1L) else -1L
            call.response.header(HttpHeaders.AcceptRanges, "bytes")
            if (isPartial && totalLength > 0) {
                call.response.header(HttpHeaders.ContentRange, "bytes $start-$end/$totalLength")
            }
            if (contentLength >= 0) {
                call.response.header(HttpHeaders.ContentLength, contentLength.toString())
            }

            val status = if (isPartial) HttpStatusCode.PartialContent else HttpStatusCode.OK
            val contentType = runCatching { ContentType.parse(file.mimeType) }
                .getOrElse { ContentType.Application.OctetStream }

            call.respondBytesWriter(contentType = contentType, status = status) {
                FileInputStream(descriptor.fileDescriptor).use { fis ->
                    if (descriptor.startOffset > 0 || start > 0) {
                        fis.channel.position(descriptor.startOffset + start)
                    }
                    val buffer = ByteArray(64 * 1024)
                    var remaining = if (contentLength > 0) contentLength else Long.MAX_VALUE
                    while (remaining > 0) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = fis.read(buffer, 0, toRead)
                        if (read <= 0) break
                        writeFully(buffer, 0, read)
                        remaining -= read
                        ServerStateHolder.recordBytesTransferred(read.toLong())
                    }
                }
            }
        }
    }

    private suspend fun ApplicationCall.requireSession(): PortalSession? {
        val bearer = request.header(HttpHeaders.Authorization)
            ?.removePrefix("Bearer ")
            ?.trim()
            ?: request.queryParameters["token"]
        val session = SecurityLockManager.validatePortalToken(bearer)
        if (session == null) {
            respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
            return null
        }
        return session
    }

    private fun ApplicationCall.hasValidUnlock(): Boolean {
        val token = request.header("X-PocketCloud-Unlock") ?: request.queryParameters["unlock"]
        return SecurityLockManager.isUnlockTokenValid(token)
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            while (isActive) {
                ServerStateHolder.flushBandwidthWindow()
                val stat = StatFs(Environment.getDataDirectory().path)
                val free = stat.availableBytes
                val total = stat.totalBytes
                val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    when (pm.currentThermalStatus) {
                        PowerManager.THERMAL_STATUS_NONE -> "Nominal"
                        PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
                        PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                        PowerManager.THERMAL_STATUS_SEVERE,
                        PowerManager.THERMAL_STATUS_CRITICAL -> "Hot"
                        else -> "Nominal"
                    }
                } else "Nominal"

                val ip = ConnectionManager.getLocalIpAddress()
                ServerStateHolder.updateState {
                    it.copy(
                        localIp = ip,
                        thermalStatus = thermal,
                        freeStorageBytes = free,
                        totalStorageBytes = total
                    )
                }
                delay(1000L)
            }
        }
    }

    private fun logEvent(type: String, actor: String, detail: String, bytes: Long = 0L) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        ServerStateHolder.emitLiveEvent("[$time] $type: $detail")
        serviceScope.launch {
            val dao = PocketCloudDatabase.getInstance(applicationContext).dao()
            dao.insertLog(
                ServerLogEntity(
                    eventType = type,
                    actor = actor,
                    detail = detail,
                    bytesTransferred = bytes
                )
            )
            dao.trimOldLogs()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "PocketCloud Server",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the PocketCloud media and file server running"
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ServerEngineService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("PocketCloud Server Active")
            .setContentText(content)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop Server", stopIntent)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(content))
    }

    private fun guessMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            else -> ContentType.defaultForFileExtension(ext).toString()
        }
    }

    companion object {
        private const val TAG = "ServerEngineService"
        private const val CHANNEL_ID = "pocketcloud_server_channel"
        private const val NOTIFICATION_ID = 4210
        const val ACTION_STOP = "com.example.server.ACTION_STOP"

        fun start(context: Context) {
            val intent = Intent(context, ServerEngineService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ServerEngineService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }
}
