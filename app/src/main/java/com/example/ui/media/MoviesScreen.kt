package com.example.ui.media

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.MovieEntity
import com.example.ui.components.EditorialEmptyState
import com.example.ui.components.PocketCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.LocalPocketCloudExtras

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoviesScreen(
    movies: List<MovieEntity>,
    isScanning: Boolean,
    onPickMoviesFolder: (Uri) -> Unit,
    onPlayMovie: (MovieEntity) -> Unit
) {
    val extras = LocalPocketCloudExtras.current
    var selectedMovie by remember { mutableStateOf<MovieEntity?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onPickMoviesFolder(uri)
    }

    val continueWatching = remember(movies) {
        movies.filter { it.lastPositionMs > 5000L && it.durationMs > 0L }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                SectionHeader(
                    title = "Movies",
                    subtitle = if (isScanning) "Scanning & fetching metadata..." else "${movies.size} indexed on device",
                    trailing = {
                        OutlinedButton(
                            onClick = { folderPicker.launch(null) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("pick_movies_folder_button")
                        ) {
                            Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Folder")
                        }
                    }
                )
            }

            if (isScanning) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            if (continueWatching.isNotEmpty()) {
                item {
                    Text("Continue Watching", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(continueWatching, key = { "cw_${it.id}" }) { movie ->
                            val progress = (movie.lastPositionMs.toFloat() / movie.durationMs.toFloat()).coerceIn(0f, 1f)
                            Column(
                                modifier = Modifier
                                    .width(210.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .border(1.dp, extras.hairlineBorder, RoundedCornerShape(14.dp))
                                    .clickable { onPlayMovie(movie) }
                            ) {
                                AsyncImage(
                                    model = movie.backdropUrl.ifBlank { movie.posterUrl.ifBlank { R.drawable.img_empty_movies } },
                                    contentDescription = movie.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 9f)
                                )
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Column(Modifier.padding(10.dp)) {
                                    Text(movie.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${(progress * 100).toInt()}% watched", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            if (movies.isEmpty()) {
                item {
                    EditorialEmptyState(
                        imageRes = R.drawable.img_empty_movies,
                        title = "Designate a Movies Folder",
                        description = "Choose any folder on internal storage or SD card. PocketCloud parses titles, enriches posters via TMDB or Gemini Search Grounding, and streams over HTTP 206.",
                        actionLabel = "Select Movies Folder",
                        onAction = { folderPicker.launch(null) },
                        actionTestTag = "empty_movies_pick_button"
                    )
                }
            } else {
                item {
                    // Fixed-height grid inside scroll or chunked 2-column rows for smooth NestedScroll
                    val rows = movies.chunked(2)
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        rows.forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                pair.forEach { movie ->
                                    MoviePosterCard(
                                        movie = movie,
                                        onClick = { selectedMovie = movie },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }

    selectedMovie?.let { movie ->
        ModalBottomSheet(
            onDismissRequest = { selectedMovie = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(movie.title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${movie.year} • ${movie.genres} • ★ ${movie.rating} • ${movie.metadataSource}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(movie.synopsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (movie.groundingSources.isNotBlank()) {
                    PocketCard {
                        Text("Google Search Grounding Sources", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(movie.groundingSources, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Button(
                    onClick = {
                        selectedMovie = null
                        onPlayMovie(movie)
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("play_movie_button")
                ) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (movie.lastPositionMs > 5000L) "Resume Playback" else "Play Movie")
                }
            }
        }
    }
}

@Composable
private fun MoviePosterCard(
    movie: MovieEntity,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extras = LocalPocketCloudExtras.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, extras.hairlineBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .background(extras.elevatedSurface)
        ) {
            AsyncImage(
                model = movie.posterUrl.ifBlank { R.drawable.img_empty_movies },
                contentDescription = movie.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (movie.rating != "--") {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.8f))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Star, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(movie.rating, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Column(Modifier.padding(12.dp)) {
            Text(movie.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${movie.year.ifBlank { "Video" }} • ${movie.metadataSource}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
