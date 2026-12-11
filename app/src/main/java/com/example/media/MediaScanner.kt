package com.example.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.example.BuildConfig
import com.example.ai.GeminiMediaAndDiagnosticsService
import com.example.data.local.MovieEntity
import com.example.data.local.PocketCloudDatabase
import com.example.data.local.SharedFolderEntity
import com.example.data.local.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MediaScanner(
    private val context: Context,
    private val geminiService: GeminiMediaAndDiagnosticsService = GeminiMediaAndDiagnosticsService()
) {
    private val dao = PocketCloudDatabase.getInstance(context).dao()
    private val tmdb by lazy { TmdbApiService.create() }

    suspend fun scanFolder(folderUri: Uri, category: String): Int = withContext(Dispatchers.IO) {
        val tree = DocumentFile.fromTreeUri(context, folderUri) ?: return@withContext 0
        val folderName = tree.name ?: category.lowercase().replaceFirstChar { it.uppercase() }
        val files = collectFilesRecursive(tree, maxDepth = 3)

        when (category) {
            "MOVIES" -> {
                val videoExts = setOf("mp4", "mkv", "mov", "avi", "webm", "m4v")
                val videoDocs = files.filter { doc ->
                    val ext = doc.name.orEmpty().substringAfterLast('.', "").lowercase()
                    ext in videoExts || doc.type?.startsWith("video/") == true
                }
                val entities = videoDocs.map { doc ->
                    indexMovieDocument(doc, folderUri.toString())
                }
                dao.deleteMoviesForFolder(folderUri.toString())
                dao.upsertMovies(entities)
                dao.upsertSharedFolder(SharedFolderEntity(folderUri.toString(), folderName, "MOVIES", entities.size))
                entities.size
            }
            "MUSIC" -> {
                val audioExts = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus")
                val audioDocs = files.filter { doc ->
                    val ext = doc.name.orEmpty().substringAfterLast('.', "").lowercase()
                    ext in audioExts || doc.type?.startsWith("audio/") == true
                }
                val entities = audioDocs.map { doc ->
                    indexTrackDocument(doc, folderName, folderUri.toString())
                }
                dao.deleteTracksForFolder(folderUri.toString())
                dao.upsertTracks(entities)
                dao.upsertSharedFolder(SharedFolderEntity(folderUri.toString(), folderName, "MUSIC", entities.size))
                entities.size
            }
            else -> {
                val count = files.size
                dao.upsertSharedFolder(SharedFolderEntity(folderUri.toString(), folderName, "FILES", count))
                count
            }
        }
    }

    private suspend fun indexMovieDocument(doc: DocumentFile, folderUri: String): MovieEntity {
        val fileName = doc.name ?: "Movie.mp4"
        val id = doc.uri.toString().hashCode().toUInt().toString(16)
        val existing = dao.getMovieById(id)
        val (parsedTitle, parsedYear) = parseTitleAndYear(fileName)
        val durationMs = extractDuration(doc.uri)

        val tmdbKey = runCatching { BuildConfig.TMDB_API_KEY }.getOrDefault("")
        val hasValidTmdbKey = tmdbKey.isNotBlank() && tmdbKey != "MY_TMDB_API_KEY"

        var title = parsedTitle
        var year = parsedYear
        var posterUrl = existing?.posterUrl.orEmpty()
        var backdropUrl = existing?.backdropUrl.orEmpty()
        var genres = existing?.genres ?: "Movie"
        var rating = existing?.rating ?: "--"
        var synopsis = existing?.synopsis ?: "Ready for HTTP 206 hardware streaming."
        var source = existing?.metadataSource ?: "Filename"
        var groundingSources = existing?.groundingSources.orEmpty()

        if (existing == null || existing.metadataSource == "Filename") {
            var enrichedFromTmdb = false
            if (hasValidTmdbKey) {
                runCatching {
                    val res = tmdb.searchMovie(tmdbKey, parsedTitle, parsedYear.ifBlank { null })
                    val hit = res.results.firstOrNull()
                    if (hit != null) {
                        title = hit.title.ifBlank { parsedTitle }
                        year = hit.releaseDate?.take(4).orEmpty().ifBlank { parsedYear }
                        posterUrl = hit.posterPath?.let { TmdbApiService.POSTER_BASE + it }.orEmpty()
                        backdropUrl = hit.backdropPath?.let { TmdbApiService.BACKDROP_BASE + it }.orEmpty()
                        rating = if (hit.voteAverage > 0) String.format("%.1f", hit.voteAverage) else "--"
                        synopsis = hit.overview.ifBlank { synopsis }
                        source = "TMDB"
                        enrichedFromTmdb = true
                    }
                }.onFailure { Log.w(TAG, "TMDB lookup failed, falling back to Gemini Search", it) }
            }

            if (!enrichedFromTmdb) {
                val grounded = geminiService.lookupMovieWithSearchGrounding(parsedTitle, parsedYear)
                if (grounded != null) {
                    title = grounded.title
                    year = grounded.year
                    genres = grounded.genres
                    rating = grounded.rating
                    synopsis = grounded.synopsis
                    if (grounded.posterUrl.isNotBlank()) posterUrl = grounded.posterUrl
                    if (grounded.backdropUrl.isNotBlank()) backdropUrl = grounded.backdropUrl
                    source = "Gemini Search Grounding"
                    groundingSources = grounded.groundingSources.joinToString(" • ")
                }
            }
        }

        return MovieEntity(
            id = id,
            uriString = doc.uri.toString(),
            fileName = fileName,
            title = title,
            year = year,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            genres = genres,
            rating = rating,
            synopsis = synopsis,
            durationMs = durationMs,
            lastPositionMs = existing?.lastPositionMs ?: 0L,
            sizeBytes = doc.length(),
            folderUri = folderUri,
            metadataSource = source,
            groundingSources = groundingSources
        )
    }

    private fun indexTrackDocument(doc: DocumentFile, folderName: String, folderUri: String): TrackEntity {
        val fileName = doc.name ?: "Track.mp3"
        val id = doc.uri.toString().hashCode().toUInt().toString(16)
        val retriever = MediaMetadataRetriever()
        var title = fileName.substringBeforeLast('.')
        var artist = "Unknown Artist"
        var album = "Unknown Album"
        var year = ""
        var durationMs = 0L
        var artPath = ""

        runCatching {
            retriever.setDataSource(context, doc.uri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: title
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() } ?: artist
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() } ?: album
            year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR).orEmpty()
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L

            val artBytes = retriever.embeddedPicture
            if (artBytes != null && artBytes.isNotEmpty()) {
                val artDir = File(context.cacheDir, "album_art").apply { mkdirs() }
                val artFile = File(artDir, "$id.jpg")
                FileOutputStream(artFile).use { it.write(artBytes) }
                artPath = artFile.absolutePath
            }
        }
        runCatching { retriever.release() }

        return TrackEntity(
            id = id,
            uriString = doc.uri.toString(),
            fileName = fileName,
            title = title,
            artist = artist,
            album = album,
            year = year,
            durationMs = durationMs,
            folderName = folderName,
            folderUri = folderUri,
            artCachePath = artPath,
            sizeBytes = doc.length()
        )
    }

    private fun extractDuration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun collectFilesRecursive(dir: DocumentFile, maxDepth: Int, depth: Int = 0): List<DocumentFile> {
        if (depth > maxDepth) return emptyList()
        val result = mutableListOf<DocumentFile>()
        dir.listFiles().forEach { child ->
            if (child.isFile) result.add(child)
            else if (child.isDirectory && depth < maxDepth) {
                result.addAll(collectFilesRecursive(child, maxDepth, depth + 1))
            }
        }
        return result
    }

    private fun parseTitleAndYear(fileName: String): Pair<String, String> {
        val base = fileName.substringBeforeLast('.')
            .replace('.', ' ')
            .replace('_', ' ')
            .replace(Regex("\\b(1080p|2160p|720p|4K|HDR|BluRay|WEB-DL|x264|x265|HEVC)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val yearMatch = Regex("\\b(19\\d{2}|20\\d{2})\\b").find(base)
        val year = yearMatch?.value.orEmpty()
        val title = if (yearMatch != null) {
            base.substring(0, yearMatch.range.first).trim(' ', '(', '[', '-')
        } else base
        return title.ifBlank { fileName.substringBeforeLast('.') } to year
    }

    companion object {
        private const val TAG = "MediaScanner"
    }
}
