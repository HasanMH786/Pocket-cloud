package com.example.ui.media

import android.content.ComponentName
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.TrackEntity
import com.example.media.PocketAudioService
import com.example.ui.components.EditorialEmptyState
import com.example.ui.components.PocketCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.LocalPocketCloudExtras
import java.io.File

@Composable
fun MusicScreen(
    tracks: List<TrackEntity>,
    activeTrack: TrackEntity?,
    onPickMusicFolder: (Uri) -> Unit,
    onSelectTrack: (TrackEntity) -> Unit,
    onAssignPlaylist: (String, String) -> Unit
) {
    val context = LocalContext.current
    val extras = LocalPocketCloudExtras.current
    var selectedFilter by remember { mutableIntStateOf(0) } // 0=Tracks, 1=Albums, 2=Folders, 3=Playlists
    var isPlaying by remember { mutableStateOf(false) }
    var mediaController by remember { mutableStateOf<MediaController?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onPickMusicFolder(uri)
    }

    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PocketAudioService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            runCatching {
                val controller = future.get()
                controller.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        isPlaying = playing
                    }
                })
                mediaController = controller
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            MediaController.releaseFuture(future)
        }
    }

    fun playTrackWithController(track: TrackEntity) {
        onSelectTrack(track)
        val controller = mediaController ?: return
        val item = MediaItem.Builder()
            .setUri(Uri.parse(track.uriString))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .build()
            )
            .build()
        controller.setMediaItem(item)
        controller.prepare()
        controller.play()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SectionHeader(
                    title = "Music",
                    subtitle = "${tracks.size} ID3-indexed tracks",
                    trailing = {
                        OutlinedButton(
                            onClick = { folderPicker.launch(null) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("pick_music_folder_button")
                        ) {
                            Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Folder")
                        }
                    }
                )
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Tracks", "Albums", "Folders", "Playlists").forEachIndexed { idx, label ->
                        FilterChip(
                            selected = selectedFilter == idx,
                            onClick = { selectedFilter = idx },
                            label = { Text(label) }
                        )
                    }
                }
            }

            if (tracks.isEmpty()) {
                item {
                    EditorialEmptyState(
                        imageRes = R.drawable.img_empty_music,
                        title = "Designate a Music Folder",
                        description = "Scan any folder for MP3, FLAC, WAV, or M4A audio. PocketCloud extracts ID3 artist, album, year, and cover art for background MediaSession playback.",
                        actionLabel = "Select Music Folder",
                        onAction = { folderPicker.launch(null) },
                        actionTestTag = "empty_music_pick_button"
                    )
                }
            } else {
                when (selectedFilter) {
                    0 -> {
                        items(tracks, key = { it.id }) { track ->
                            TrackRow(
                                track = track,
                                isActive = activeTrack?.id == track.id,
                                onPlay = { playTrackWithController(track) },
                                onTogglePlaylist = {
                                    val next = if (track.playlistName == "Chill") "Favorites" else "Chill"
                                    onAssignPlaylist(track.id, next)
                                }
                            )
                        }
                    }
                    1 -> {
                        val albums = tracks.groupBy { it.album }
                        items(albums.entries.toList(), key = { it.key }) { (album, list) ->
                            PocketCard(onClick = { list.firstOrNull()?.let(::playTrackWithController) }) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(Icons.Filled.Album, null, tint = MaterialTheme.colorScheme.primary)
                                    Column {
                                        Text(album, style = MaterialTheme.typography.titleMedium)
                                        Text("${list.size} tracks • ${list.firstOrNull()?.artist.orEmpty()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    2 -> {
                        val folders = tracks.groupBy { it.folderName }
                        items(folders.entries.toList(), key = { it.key }) { (folder, list) ->
                            PocketCard(onClick = { list.firstOrNull()?.let(::playTrackWithController) }) {
                                Text(folder, style = MaterialTheme.typography.titleMedium)
                                Text("${list.size} audio files", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    else -> {
                        val playlists = tracks.groupBy { it.playlistName }
                        items(playlists.entries.toList(), key = { it.key }) { (pl, list) ->
                            PocketCard(onClick = { list.firstOrNull()?.let(::playTrackWithController) }) {
                                Text(pl, style = MaterialTheme.typography.titleMedium)
                                Text("${list.size} tracks in playlist", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Persistent Mini-Player Bar
        activeTrack?.let { track ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, extras.hairlineBorder)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (track.artCachePath.isNotBlank()) {
                        AsyncImage(
                            model = File(track.artCachePath),
                            contentDescription = track.album,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                    } else {
                        Icon(Icons.Filled.MusicNote, null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Column {
                        Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                IconButton(
                    onClick = {
                        val controller = mediaController
                        if (controller != null) {
                            if (controller.isPlaying) controller.pause() else controller.play()
                        }
                    },
                    modifier = Modifier.testTag("mini_player_toggle_button")
                ) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = "Play or Pause",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackRow(
    track: TrackEntity,
    isActive: Boolean,
    onPlay: () -> Unit,
    onTogglePlaylist: () -> Unit
) {
    PocketCard(onClick = onPlay) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (track.artCachePath.isNotBlank()) {
                    AsyncImage(
                        model = File(track.artCachePath),
                        contentDescription = track.album,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                } else {
                    Icon(
                        Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${track.artist} • ${track.album}${if (track.year.isNotBlank()) " (${track.year})" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(onClick = onTogglePlaylist) {
                Icon(Icons.Filled.PlaylistAdd, contentDescription = "Assign playlist")
            }
        }
    }
}
