package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PocketCloudDao {
    // Movies
    @Query("SELECT * FROM movies ORDER BY updatedAtMs DESC")
    fun observeMovies(): Flow<List<MovieEntity>>

    @Query("SELECT * FROM movies ORDER BY title ASC")
    suspend fun getAllMoviesOnce(): List<MovieEntity>

    @Query("SELECT * FROM movies WHERE id = :id LIMIT 1")
    suspend fun getMovieById(id: String): MovieEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMovies(movies: List<MovieEntity>)

    @Query("UPDATE movies SET lastPositionMs = :positionMs, updatedAtMs = :updatedAt WHERE id = :id")
    suspend fun updateWatchPosition(id: String, positionMs: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM movies WHERE folderUri = :folderUri")
    suspend fun deleteMoviesForFolder(folderUri: String)

    // Tracks
    @Query("SELECT * FROM tracks ORDER BY album ASC, title ASC")
    fun observeTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks ORDER BY album ASC, title ASC")
    suspend fun getAllTracksOnce(): List<TrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(tracks: List<TrackEntity>)

    @Query("UPDATE tracks SET playlistName = :playlist WHERE id = :trackId")
    suspend fun assignTrackPlaylist(trackId: String, playlist: String)

    @Query("DELETE FROM tracks WHERE folderUri = :folderUri")
    suspend fun deleteTracksForFolder(folderUri: String)

    // Shared Folders
    @Query("SELECT * FROM shared_folders ORDER BY addedAtMs DESC")
    fun observeSharedFolders(): Flow<List<SharedFolderEntity>>

    @Query("SELECT * FROM shared_folders")
    suspend fun getSharedFoldersOnce(): List<SharedFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSharedFolder(folder: SharedFolderEntity)

    @Query("DELETE FROM shared_folders WHERE uriString = :uriString")
    suspend fun deleteSharedFolder(uriString: String)

    // Locked Entries
    @Query("SELECT * FROM locked_entries ORDER BY createdAtMs DESC")
    fun observeLockedEntries(): Flow<List<LockedEntryEntity>>

    @Query("SELECT * FROM locked_entries")
    suspend fun getLockedEntriesOnce(): List<LockedEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLockedEntry(entry: LockedEntryEntity)

    @Query("DELETE FROM locked_entries WHERE targetUri = :targetUri")
    suspend fun deleteLockedEntry(targetUri: String)

    // Saved Peers
    @Query("SELECT * FROM saved_peers ORDER BY lastConnectedAtMs DESC")
    fun observeSavedPeers(): Flow<List<SavedPeerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: SavedPeerEntity)

    @Query("DELETE FROM saved_peers WHERE peerId = :peerId")
    suspend fun deletePeer(peerId: String)

    // Server Logs
    @Query("SELECT * FROM server_logs ORDER BY timestampMs DESC LIMIT 150")
    fun observeServerLogs(): Flow<List<ServerLogEntity>>

    @Query("SELECT * FROM server_logs ORDER BY timestampMs DESC LIMIT 80")
    suspend fun getRecentLogsOnce(): List<ServerLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: ServerLogEntity)

    @Query("DELETE FROM server_logs WHERE id NOT IN (SELECT id FROM server_logs ORDER BY timestampMs DESC LIMIT 300)")
    suspend fun trimOldLogs()
}
