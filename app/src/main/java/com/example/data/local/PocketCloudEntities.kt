package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "movies")
data class MovieEntity(
    @PrimaryKey val id: String,
    val uriString: String,
    val fileName: String,
    val title: String,
    val year: String,
    val posterUrl: String,
    val backdropUrl: String,
    val genres: String,
    val rating: String,
    val synopsis: String,
    val durationMs: Long,
    val lastPositionMs: Long = 0L,
    val sizeBytes: Long,
    val folderUri: String,
    val metadataSource: String,
    val groundingSources: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val id: String,
    val uriString: String,
    val fileName: String,
    val title: String,
    val artist: String,
    val album: String,
    val year: String,
    val durationMs: Long,
    val folderName: String,
    val folderUri: String,
    val artCachePath: String = "",
    val playlistName: String = "Favorites",
    val sizeBytes: Long
)

@Entity(tableName = "shared_folders")
data class SharedFolderEntity(
    @PrimaryKey val uriString: String,
    val displayName: String,
    val category: String, // "MOVIES", "MUSIC", "FILES"
    val itemCount: Int = 0,
    val addedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "locked_entries")
data class LockedEntryEntity(
    @PrimaryKey val targetUri: String,
    val displayName: String,
    val lockType: String, // "PIN", "PASSWORD", "BIOMETRIC"
    val salt: String,
    val secretHash: String,
    val hiddenFromGuests: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "saved_peers")
data class SavedPeerEntity(
    @PrimaryKey val peerId: String,
    val name: String,
    val host: String,
    val port: Int,
    val serverCode: String,
    val transport: String, // "LAN", "RELAY", "NEARBY", "WIFI_DIRECT", "NFC"
    val lastConnectedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "server_logs")
data class ServerLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val eventType: String,
    val actor: String,
    val detail: String,
    val bytesTransferred: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis()
)
