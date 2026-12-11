package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.random.Random

private val Context.pocketPrefs by preferencesDataStore(name = "pocketcloud_prefs")

data class PocketCloudSettings(
    val themeMode: ThemeMode = ThemeMode.OLED_DARK,
    val serverPort: Int = 8421,
    val serverCode: String = "",
    val adminPin: String = "2468",
    val guestReadOnlyEnabled: Boolean = true,
    val relayUrl: String = "wss://relay.pocketcloud.local/ws",
    val updateManifestUrl: String = "http://127.0.0.1:8421/api/updater/manifest.json",
    val biometricLockEnabled: Boolean = false
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SERVER_PORT = intPreferencesKey("server_port")
        val SERVER_CODE = stringPreferencesKey("server_code")
        val ADMIN_PIN = stringPreferencesKey("admin_pin")
        val GUEST_READ_ONLY = booleanPreferencesKey("guest_read_only")
        val RELAY_URL = stringPreferencesKey("relay_url")
        val UPDATE_MANIFEST_URL = stringPreferencesKey("update_manifest_url")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
    }

    val settingsFlow: Flow<PocketCloudSettings> = context.pocketPrefs.data.map { prefs ->
        val rawTheme = prefs[Keys.THEME_MODE] ?: ThemeMode.OLED_DARK.name
        val theme = ThemeMode.entries.firstOrNull { it.name == rawTheme } ?: ThemeMode.OLED_DARK
        val port = prefs[Keys.SERVER_PORT] ?: 8421
        val code = prefs[Keys.SERVER_CODE].orEmpty()
        PocketCloudSettings(
            themeMode = theme,
            serverPort = port,
            serverCode = code,
            adminPin = prefs[Keys.ADMIN_PIN] ?: "2468",
            guestReadOnlyEnabled = prefs[Keys.GUEST_READ_ONLY] ?: true,
            relayUrl = prefs[Keys.RELAY_URL] ?: "wss://relay.pocketcloud.local/ws",
            updateManifestUrl = prefs[Keys.UPDATE_MANIFEST_URL] ?: "http://127.0.0.1:$port/api/updater/manifest.json",
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false
        )
    }

    suspend fun ensureServerCode(): String {
        val current = settingsFlow.first()
        if (current.serverCode.isNotBlank()) return current.serverCode
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val generated = "PC-" + (1..4).map { chars[Random.nextInt(chars.length)] }.joinToString("")
        context.pocketPrefs.edit { it[Keys.SERVER_CODE] = generated }
        return generated
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.pocketPrefs.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setServerPort(port: Int) {
        context.pocketPrefs.edit { it[Keys.SERVER_PORT] = port.coerceIn(1024, 65535) }
    }

    suspend fun setAdminPin(pin: String) {
        context.pocketPrefs.edit { it[Keys.ADMIN_PIN] = pin.ifBlank { "2468" } }
    }

    suspend fun setGuestReadOnly(enabled: Boolean) {
        context.pocketPrefs.edit { it[Keys.GUEST_READ_ONLY] = enabled }
    }

    suspend fun setRelayUrl(url: String) {
        context.pocketPrefs.edit { it[Keys.RELAY_URL] = url.trim() }
    }

    suspend fun setUpdateManifestUrl(url: String) {
        context.pocketPrefs.edit { it[Keys.UPDATE_MANIFEST_URL] = url.trim() }
    }

    suspend fun setBiometricLock(enabled: Boolean) {
        context.pocketPrefs.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }
}
