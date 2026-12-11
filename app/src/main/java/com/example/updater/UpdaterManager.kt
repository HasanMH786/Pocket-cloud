package com.example.updater

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val changelog: String,
    val apkUrl: String,
    val hasUpdate: Boolean
)

sealed interface UpdaterUiState {
    data object Idle : UpdaterUiState
    data object Checking : UpdaterUiState
    data class Available(val info: UpdateInfo) : UpdaterUiState
    data class UpToDate(val currentVersion: String) : UpdaterUiState
    data class Downloading(val progressPct: Int) : UpdaterUiState
    data class Ready(val message: String) : UpdaterUiState
    data class Error(val message: String) : UpdaterUiState
}

class UpdaterManager(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<UpdaterUiState>(UpdaterUiState.Idle)
    val state: StateFlow<UpdaterUiState> = _state.asStateFlow()

    suspend fun checkForUpdates(manifestUrl: String) = withContext(Dispatchers.IO) {
        _state.value = UpdaterUiState.Checking
        runCatching {
            val req = Request.Builder().url(manifestUrl).build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("HTTP ${res.code} checking manifest")
                val body = res.body?.string().orEmpty()
                val json = JSONObject(body)
                val remoteCode = json.optInt("versionCode", BuildConfig.VERSION_CODE)
                val remoteName = json.optString("versionName", BuildConfig.VERSION_NAME)
                val changelog = json.optString("changelog", "Stability & streaming improvements.")
                val apkUrl = json.optString("apkUrl", "")
                val hasUpdate = remoteCode > BuildConfig.VERSION_CODE
                val info = UpdateInfo(remoteCode, remoteName, changelog, apkUrl, hasUpdate)
                if (hasUpdate) {
                    _state.value = UpdaterUiState.Available(info)
                } else {
                    _state.value = UpdaterUiState.UpToDate(BuildConfig.VERSION_NAME)
                }
            }
        }.onFailure { e ->
            _state.value = UpdaterUiState.Error(e.localizedMessage ?: "Failed to reach update server")
        }
    }

    suspend fun downloadAndInstall(info: UpdateInfo) = withContext(Dispatchers.IO) {
        if (info.apkUrl.isBlank()) {
            _state.value = UpdaterUiState.Error("No APK URL specified in manifest.")
            return@withContext
        }
        val canDirectInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
        if (!canDirectInstall) {
            withContext(Dispatchers.Main) {
                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(info.apkUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(browserIntent)
            }
            _state.value = UpdaterUiState.Ready("Opened release download in system installer.")
            return@withContext
        }

        _state.value = UpdaterUiState.Downloading(0)
        runCatching {
            val outDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(outDir, "pocketcloud_update.apk")
            val req = Request.Builder().url(info.apkUrl).build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("Download failed (HTTP ${res.code})")
                val body = res.body ?: error("Empty APK body")
                val total = body.contentLength()
                var readTotal = 0L
                val buf = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(apkFile).use { output ->
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                            readTotal += r
                            if (total > 0) {
                                _state.value = UpdaterUiState.Downloading(((readTotal * 100) / total).toInt())
                            }
                        }
                    }
                }
            }
            installViaPackageInstaller(apkFile)
            _state.value = UpdaterUiState.Ready("Update staged via PackageInstaller.")
        }.onFailure { e ->
            _state.value = UpdaterUiState.Error(e.localizedMessage ?: "Update install failed")
        }
    }

    private fun installViaPackageInstaller(apkFile: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("pocketcloud_apk", 0, apkFile.length()).use { out ->
                FileInputStream(apkFile).use { input -> input.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, context.javaClass)
            val pending = PendingIntent.getActivity(
                context,
                sessionId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            session.commit(pending.intentSender)
        }
    }
}
