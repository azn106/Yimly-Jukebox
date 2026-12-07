package com.example.data.repository

import com.example.data.api.YimlyApiService
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.example.data.datastore.PreferencesManager
import com.example.data.datastore.ServerUrlConfig
import com.example.data.db.LyricResourceEntity
import com.example.data.db.MusicDao
import com.example.data.db.PlayHistoryEntity
import com.example.data.db.PlaylistEntity
import com.example.data.db.PlaylistSongCrossRef
import com.example.data.db.toEntity
import com.example.data.models.AddPlaylistSongRequest
import com.example.data.models.Album
import com.example.data.models.Artist
import com.example.data.models.Collaborator
import com.example.data.models.CreatePlaylistRequest
import com.example.data.models.LyricsData
import com.example.data.models.LyricsFormatMode
import com.example.data.models.Playlist
import com.example.data.models.SearchResult
import com.example.data.models.SharePlaylistRequest
import com.example.data.models.Song
import com.example.data.models.ExternalTrack
import com.example.data.models.UpdatePlaylistRequest
import com.example.lyrics.LyricsFormatUtils
import com.example.lyrics.LyricsParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import retrofit2.HttpException
import android.util.Log
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.io.IOException
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.ResponseBody

internal fun selectLyricsContent(
    lrc: String?,
    elrc: String?,
    mode: LyricsFormatMode
): String? = when (mode) {
    LyricsFormatMode.ELRC -> elrc?.takeIf { it.isNotBlank() } ?: lrc?.takeIf { it.isNotBlank() }
    LyricsFormatMode.LRC -> {
        val standard = lrc?.takeIf { it.isNotBlank() }
        when {
            standard != null && LyricsFormatUtils.hasWordTimingTags(standard) ->
                LyricsFormatUtils.convertElrcToLrc(standard)
            standard != null -> standard
            else -> elrc?.takeIf { it.isNotBlank() }?.let(LyricsFormatUtils::convertElrcToLrc)
        }
    }
}

private const val MAX_COLLECTION_QUEUE_TRACKS = 10_000

private data class SyncBatch(
    val remoteSongs: List<Song>?,
    val isCompleteSync: Boolean,
    val remoteFavorites: List<Song>?,
    val remoteAlbums: List<Album>?,
    val remoteArtists: List<Artist>?,
    val remotePlaylists: List<Playlist>?
)

data class ResolvedTrack(
    val song: Song,
    val normalUrl: String,
    val instrumentalUrl: String?,
    val playableUrl: String,
    val hasInstrumental: Boolean,
    val isInstrumentalActive: Boolean
)

class MusicRepository(
    private val musicDao: MusicDao,
    private val apiService: YimlyApiService,
    private val coroutineScope: CoroutineScope,
    private val context: android.content.Context? = null,
    private val preferencesManager: PreferencesManager? = null,
    private val activeTokenProvider: (() -> String?)? = null
) {

    private val playlistLastSyncTimes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val catalogueRefreshVersion = MutableStateFlow(0L)

    fun refreshCatalogue() {
        catalogueRefreshVersion.value = catalogueRefreshVersion.value + 1L
    }

    private val instantSearchCacheLock = Any()
    private val instantSearchCache = object : LinkedHashMap<String, SearchResult>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SearchResult>?): Boolean = size > 32
    }

    fun pagedSongs(sort: String = "title", order: String = "asc"): Flow<PagingData<Song>> =
        Pager(
            config = PagingConfig(
                pageSize = 20,
                initialLoadSize = 20,
                prefetchDistance = 5,
                enablePlaceholders = false,
                maxSize = 100
            ),
            pagingSourceFactory = { CataloguePagingSource(apiService, sort, order) }
        ).flow

    fun pagedSearchSongs(query: String): Flow<PagingData<Song>> =
        Pager(
            config = PagingConfig(pageSize = 20, initialLoadSize = 20, prefetchDistance = 5,
                enablePlaceholders = false, maxSize = 100),
            pagingSourceFactory = { SearchCataloguePagingSource(apiService, query) }
        ).flow

    fun pagedAlbums(): Flow<PagingData<Album>> =
        Pager(
            config = PagingConfig(pageSize = 20, initialLoadSize = 20, prefetchDistance = 5,
                enablePlaceholders = false, maxSize = 100),
            pagingSourceFactory = { AlbumCataloguePagingSource(apiService) }
        ).flow

    fun pagedArtists(): Flow<PagingData<Artist>> =
        Pager(
            config = PagingConfig(pageSize = 20, initialLoadSize = 20, prefetchDistance = 5,
                enablePlaceholders = false, maxSize = 100),
            pagingSourceFactory = { ArtistCataloguePagingSource(apiService) }
        ).flow

    fun pagedAlbumSongs(albumId: String): Flow<PagingData<Song>> {
        val id = albumId.toLongOrNull()
        return Pager(
            config = PagingConfig(pageSize = 20, initialLoadSize = 20, prefetchDistance = 5,
                enablePlaceholders = false, maxSize = 100),
            pagingSourceFactory = {
                if (id == null) InvalidCataloguePagingSource()
                else AlbumTracksPagingSource(apiService, id)
            }
        ).flow
    }

    fun pagedArtistSongs(artistId: String): Flow<PagingData<Song>> {
        val id = artistId.toLongOrNull()
        return Pager(
            config = PagingConfig(pageSize = 20, initialLoadSize = 20, prefetchDistance = 5,
                enablePlaceholders = false, maxSize = 100),
            pagingSourceFactory = {
                if (id == null) InvalidCataloguePagingSource()
                else ArtistTracksPagingSource(apiService, id)
            }
        ).flow
    }


    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun networkConnectivityFlow(): Flow<Boolean> = callbackFlow {
        val connectivityManager = context?.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (connectivityManager == null) {
            trySend(false)
            close()
            return@callbackFlow
        }

        fun hasValidatedInternet(): Boolean {
            val network = connectivityManager.activeNetwork ?: return false
            val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
            return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(hasValidatedInternet())
            }

            override fun onLost(network: Network) {
                trySend(hasValidatedInternet())
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(hasValidatedInternet())
            }

            override fun onUnavailable() {
                trySend(false)
            }
        }

        trySend(hasValidatedInternet())
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try {
            connectivityManager.registerNetworkCallback(request, callback)
        } catch (e: Exception) {
            Log.w("MusicRepository", "Unable to register network connectivity callback", e)
        }

        awaitClose {
            runCatching { connectivityManager.unregisterNetworkCallback(callback) }
        }
    }

    private val songResponseMoshi: Moshi by lazy {
        Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    }
    private val anyJsonAdapter by lazy { songResponseMoshi.adapter(Any::class.java) }
    private val songJsonAdapter by lazy { songResponseMoshi.adapter(Song::class.java) }

    /**
     * Decode the API's supported array/envelope formats into typed Song objects.
     * An unknown or partially malformed payload throws so a bad response cannot be
     * mistaken for a complete empty library sync.
     */
    private fun parseSongPage(responseBody: ResponseBody): List<Song> {
        val payload = anyJsonAdapter.fromJson(responseBody.string())
            ?: throw IOException("Song API returned an empty JSON payload")

        fun findItems(value: Any?, depth: Int = 0): List<*>? {
            if (value is List<*>) return value
            if (depth >= 3 || value !is Map<*, *>) return null
            for (key in listOf("songs", "data", "items", "results", "tracks")) {
                val nested = value[key] ?: continue
                val items = findItems(nested, depth + 1)
                if (items != null) return items
            }
            return null
        }

        val items = findItems(payload)
            ?: throw IOException("Unrecognised song API response structure")

        if (items.isEmpty()) return emptyList()

        val songs = items.map { item ->
            songJsonAdapter.fromJsonValue(item)
                ?: throw IOException("Song API response contained an invalid song")
        }
        if (songs.any { it.id.isBlank() || it.title.isBlank() }) {
            throw IOException("Song API response contained a song without an ID or title")
        }
        return songs
    }

    fun isPlaylistFresh(playlistId: String): Boolean {
        val lastSync = playlistLastSyncTimes[playlistId.trim()] ?: return false
        return (System.currentTimeMillis() - lastSync) < PLAYLIST_FRESHNESS_WINDOW_MS
    }

    fun markPlaylistSynced(playlistId: String, timestamp: Long = System.currentTimeMillis()) {
        val trimmed = playlistId.trim()
        if (trimmed.isNotBlank()) {
            playlistLastSyncTimes[trimmed] = timestamp
        }
    }

    fun clearPlaylistSyncCache(playlistId: String? = null) {
        if (playlistId != null) {
            playlistLastSyncTimes.remove(playlistId.trim())
        } else {
            playlistLastSyncTimes.clear()
        }
    }

    init {
        if (preferencesManager != null) {
            coroutineScope.launch(Dispatchers.IO) {
                syncWithBackend()
            }
        }
    }

    val rawAllSongs: Flow<List<Song>> = musicDao.getAllSongs().map { list -> list.map { it.toSong() } }

    val allSongs: Flow<List<Song>> = rawAllSongs.map { list -> list.filter { !it.isInstrumentalTrack } }

    suspend fun getAllSongsSnapshot(): List<Song> = withContext(Dispatchers.IO) {
        musicDao.getAllSongsList().map { it.toSong() }
    }

    /** Search the authoritative server catalogue for Android Auto; Room is an offline fallback only. */
    suspend fun searchSongs(query: String): List<Song> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.length < 2) return@withContext emptyList()
        try {
            val remote = apiService.getSongs(query = cleanQuery, limit = 50).items
                .filterNot { it.isInstrumentalTrack }
            if (remote.isNotEmpty()) musicDao.upsertSongs(remote.map { it.toEntity() })
            remote
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("MusicRepository", "Android Auto remote search failed; using bounded local cache", error)
            musicDao.searchSongs(cleanQuery).map { it.toSong() }.take(50)
        }
    }

    val recentlyAddedSongs: Flow<List<Song>> = catalogueRefreshVersion.flatMapLatest {
        flow {
            try {
                val remote = apiService.getSongs(sort = "recent", order = "desc", limit = 20).items
                    .filterNot { it.isInstrumentalTrack }
                if (remote.isNotEmpty()) musicDao.upsertSongs(remote.map { it.toEntity() })
                emit(remote)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("MusicRepository", "Remote recently-added feed failed; using local cache", error)
                emit(musicDao.getRecentlyAddedSongs().firstOrNull().orEmpty().map { it.toSong() }.filterNot { it.isInstrumentalTrack })
            }
        }
    }

    val favoriteSongs: Flow<List<Song>> = musicDao.getFavoriteSongs().map { list -> list.map { it.toSong() }.filter { !it.isInstrumentalTrack } }

    val recentlyPlayedSongs: Flow<List<Song>> = musicDao.getRecentlyPlayedSongs().map { list -> list.map { it.toSong() }.filter { !it.isInstrumentalTrack } }

    val allAlbums: Flow<List<Album>> = combine(
        musicDao.getAllAlbums().map { list -> list.map { it.toAlbum() } },
        allSongs
    ) { dbAlbums, songs ->
        if (dbAlbums.isNotEmpty()) {
            // Merge DB albums with derived albums from songs to guarantee complete library coverage
            mergeAlbums(dbAlbums, deriveAlbumsFromSongs(songs))
        } else {
            deriveAlbumsFromSongs(songs)
        }
    }

    val allArtists: Flow<List<Artist>> = combine(
        musicDao.getAllArtists().map { list -> list.map { it.toArtist() } },
        allSongs
    ) { dbArtists, songs ->
        if (dbArtists.isNotEmpty()) {
            // Merge DB artists with derived artists from songs to guarantee complete library coverage
            mergeArtists(dbArtists, deriveArtistsFromSongs(songs))
        } else {
            deriveArtistsFromSongs(songs)
        }
    }

    val allPlaylists: Flow<List<Playlist>> = musicDao.getAllPlaylists().map { list -> list.map { it.toPlaylist() } }

    /** Resolve a newly indexed download directly from the authoritative server catalogue. */
    suspend fun findRemoteSongForExternalTrack(track: ExternalTrack, excludedIds: Set<String> = emptySet()): Song? = withContext(Dispatchers.IO) {
        val titleQuery = track.title.trim().take(100)
        if (titleQuery.length < 2) return@withContext null
        val page = apiService.getSongs(query = titleQuery, limit = 100)
        val match = page.items.firstOrNull { song ->
            song.id !in excludedIds && isSameExternalTrack(song, track)
        } ?: return@withContext null
        musicDao.upsertSongs(listOf(match.toEntity()))
        match
    }

    suspend fun getSongById(id: String): Song? = withContext(Dispatchers.IO) {
        val trimmedId = id.trim()
        val localSongEntity = musicDao.getSongById(trimmedId)
        val localSong = localSongEntity?.toSong()
        if (localSong != null) {
            return@withContext localSong
        }
        try {
            val remoteSong = apiService.getSongById(trimmedId).song
            musicDao.upsertSongs(listOf(remoteSong.toEntity()))
            remoteSong
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("MusicRepository", "Remote song lookup failed for $id; returning null", e)
            null
        }
    }

    private suspend fun loadAllCollectionSongs(
        loadPage: suspend (String?) -> com.example.data.models.SongPageResponse
    ): List<Song> = withContext(Dispatchers.IO) {
        val collected = LinkedHashMap<String, Song>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val page = loadPage(cursor)
            page.items.filterNot { it.isInstrumentalTrack }.forEach { song ->
                collected.putIfAbsent(song.id, song)
            }
            if (collected.size > MAX_COLLECTION_QUEUE_TRACKS) {
                throw IOException("This collection is too large to prepare as one playback queue")
            }
            val next = page.nextCursor
            if (next == null) break
            if (!seenCursors.add(next)) {
                throw IOException("The catalogue returned a repeated cursor while preparing playback")
            }
            cursor = next
        } while (true)
        collected.values.toList()
    }

    /** Fetch every page only when the user starts a collection; browsing remains bounded. */
    suspend fun getAllSongsByAlbumIdForPlayback(albumId: String): List<Song> {
        val id = albumId.toLongOrNull() ?: return emptyList()
        return loadAllCollectionSongs { cursor ->
            apiService.getAlbumSongs(albumId = id, limit = 100, cursor = cursor)
        }
    }

    suspend fun getAllSongsByArtistIdForPlayback(artistId: String): List<Song> {
        val id = artistId.toLongOrNull() ?: return emptyList()
        return loadAllCollectionSongs { cursor ->
            apiService.getArtistSongs(artistId = id, limit = 100, cursor = cursor)
        }
    }

    /** Album detail uses an ID-scoped server query; it never depends on a locally synced catalogue. */
    fun getSongsByAlbumId(albumId: String): Flow<List<Song>> = flow {
        val numericId = albumId.toLongOrNull() ?: return@flow
        try {
            val songs = apiService.getAlbumSongs(albumId = numericId, limit = 500).items
                .filterNot { it.isInstrumentalTrack }
            if (songs.isNotEmpty()) musicDao.upsertSongs(songs.map { it.toEntity() })
            emit(songs)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("MusicRepository", "Remote album tracks failed for $albumId", error)
            emit(emptyList())
        }
    }

    /** Artist detail is scoped on the backend and independent of local catalogue contents. */
    fun getSongsByArtistId(artistId: String): Flow<List<Song>> = flow {
        val numericId = artistId.toLongOrNull() ?: return@flow
        try {
            val songs = apiService.getArtistSongs(artistId = numericId, limit = 500).items
                .filterNot { it.isInstrumentalTrack }
            if (songs.isNotEmpty()) musicDao.upsertSongs(songs.map { it.toEntity() })
            emit(songs)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("MusicRepository", "Remote artist tracks failed for $artistId", error)
            emit(emptyList())
        }
    }

    fun getSongsByAlbum(albumTitle: String): Flow<List<Song>> {
        val cleanAlbum = albumTitle.trim()
        return allSongs.map { songs ->
            songs.filter { song ->
                val sAlbum = song.album.trim()
                if (sAlbum.isNotBlank()) {
                    sAlbum.equals(cleanAlbum, ignoreCase = true)
                } else {
                    song.title.trim().equals(cleanAlbum, ignoreCase = true) ||
                    "${song.title.trim()} (Single)".equals(cleanAlbum, ignoreCase = true) ||
                    "${song.artist.trim()} - Single".equals(cleanAlbum, ignoreCase = true) ||
                    cleanAlbum.equals("Singles", ignoreCase = true)
                }
            }
        }
    }

    fun getSongsByArtist(artistName: String): Flow<List<Song>> {
        val cleanArtist = artistName.trim().lowercase()
        return allSongs.map { songs ->
            songs.filter { song ->
                val parsed = parseArtists(song.artist)
                if (parsed.isEmpty()) {
                    val songArtist = song.artist.trim().lowercase()
                    songArtist == cleanArtist ||
                    songArtist.contains(cleanArtist) ||
                    cleanArtist.contains(songArtist)
                } else {
                    parsed.any { it == cleanArtist || it.contains(cleanArtist) || cleanArtist.contains(it) }
                }
            }
        }
    }

    suspend fun findInstrumentalAudioUrl(song: Song): String? = withContext(Dispatchers.IO) {
        val direct = song.directInstrumentalAudioUrl
        if (!direct.isNullOrBlank()) return@withContext direct

        if (song.hasInstrumentalEffective) {
            return@withContext "${ServerUrlConfig.activeServerUrl.trimEnd('/')}/api/songs/${song.id}/audio?variant=instrumental"
        }

        // Room is deliberately a bounded cache, not a mirror of the full catalogue.
        // Resolve an explicitly linked instrumental by ID from Yimzo before trying
        // title/artist matching; otherwise separate instrumental rows disappear
        // from discovery after a fresh install or cache eviction.
        if (!song.instrumentalSongId.isNullOrBlank()) {
            try {
                val linked = apiService.getSongById(song.instrumentalSongId).song
                if (linked.isInstrumentalTrack) return@withContext linked.audioUrl
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("MusicRepository", "Linked instrumental lookup failed for song ${song.id}", error)
            }
        }

        val cachedSongs = rawAllSongs.firstOrNull() ?: emptyList()
        val cachedMatch = findMatchingInstrumental(song, cachedSongs)
        if (cachedMatch != null) return@withContext cachedMatch.audioUrl

        // Search the authoritative server catalogue for a separately indexed
        // instrumental. This is a bounded, title-scoped request; it does not
        // restore full-library sync or download the catalogue into Room.
        try {
            val remoteCandidates = apiService.getSongs(query = song.title, limit = 100).items
                .filter { it.id != song.id && it.isInstrumentalTrack }
            val remoteMatch = findMatchingInstrumental(song, remoteCandidates)
            if (remoteMatch != null) return@withContext remoteMatch.audioUrl
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("MusicRepository", "Remote instrumental discovery failed for song ${song.id}", error)
        }

        // Last resort: ask Yimzo for an attached instrumental variant. Never
        // silently substitute the vocal/original stream.
        "${ServerUrlConfig.activeServerUrl.trimEnd('/')}/api/songs/${song.id}/audio?variant=instrumental"
    }

    suspend fun resolvePlayableTrack(song: Song, wantInstrumental: Boolean): ResolvedTrack = withContext(Dispatchers.IO) {
        val baseUrl = ServerUrlConfig.activeServerUrl.trimEnd('/')

        // Yimzo accepts the authenticated user's bearer session on the audio
        // endpoint. Keep credentials in the Authorization header (OkHttp interceptor),
        // not in URLs, and avoid queue items expiring while waiting to play.
        val numericId = song.id.toLongOrNull()
            ?: throw IllegalArgumentException("Song ID must be numeric to request an audio stream")
        val normalUrl = "$baseUrl/api/songs/$numericId/audio?variant=${song.primaryAudioVariant}"
        // Resolve either the song's attached instrumental asset or a separately
        // indexed instrumental track linked by ID/title; never substitute vocals.
        val instUrl = findInstrumentalAudioUrl(song)
        if (wantInstrumental && instUrl.isNullOrBlank()) {
            throw IllegalStateException("Instrumental audio is not available for '${song.title}'")
        }
        val playableUrl = if (wantInstrumental) instUrl!! else normalUrl
        Log.d("MusicRepository", "resolvePlayableTrack: title='${song.title}', wantInst=$wantInstrumental")

        ResolvedTrack(
            song = song,
            normalUrl = normalUrl,
            instrumentalUrl = instUrl,
            playableUrl = playableUrl,
            hasInstrumental = song.hasInstrumentalEffective,
            isInstrumentalActive = wantInstrumental && instUrl != null
        )
    }

    fun getSongsForPlaylist(playlistId: String): Flow<List<Song>> {
        return musicDao.getSongsForPlaylist(playlistId).map { list -> list.map { it.toSong() } }
    }

    suspend fun toggleFavorite(songId: String): Boolean = withContext(Dispatchers.IO) {
        val songEntity = musicDao.getSongById(songId)
        val currentFav = songEntity?.isFavorite ?: false
        val newFav = !currentFav

        // Call server API FIRST (Server is source of truth)
        if (newFav) {
            apiService.addFavorite(songId)
        } else {
            apiService.removeFavorite(songId)
        }

        // Only update local Room cache after successful server API call
        if (songEntity != null) {
            musicDao.updateFavorite(songId, newFav)
        } else {
            try {
                val remoteSong = apiService.getSongById(songId).song
                musicDao.upsertSong(remoteSong.toEntity().copy(isFavorite = newFav))
            } catch (_: Exception) {
                musicDao.updateFavorite(songId, newFav)
            }
        }
        newFav
    }

    suspend fun recordPlayHistory(songId: String) = withContext(Dispatchers.IO) {
        musicDao.insertHistory(PlayHistoryEntity(songId = songId, playedAt = System.currentTimeMillis()))
    }

    suspend fun createPlaylist(name: String, description: String?, isPublic: Boolean = false): Playlist = withContext(Dispatchers.IO) {
        val request = CreatePlaylistRequest(name = name, description = description, isPublic = isPublic)
        val remotePlaylist = apiService.createPlaylist(request).playlist
        val freshPlaylist = remotePlaylist.copy(createdAt = System.currentTimeMillis().toString())
        musicDao.insertPlaylist(freshPlaylist.toEntity())
        freshPlaylist
    }

    suspend fun updatePlaylist(playlistId: String, name: String, description: String?, isPublic: Boolean? = null): Playlist = withContext(Dispatchers.IO) {
        val request = UpdatePlaylistRequest(name = name, description = description, isPublic = isPublic)
        val existingPlaylist = musicDao.getPlaylistById(playlistId)
        val updatedPlaylist = apiService.updatePlaylist(playlistId, request).playlist
        val freshPlaylist = updatedPlaylist.copy(
            createdAt = existingPlaylist?.createdAt?.takeIf { it.isNotBlank() } ?: updatedPlaylist.createdAt
        )
        musicDao.insertPlaylist(freshPlaylist.toEntity())
        clearPlaylistSyncCache(playlistId)
        freshPlaylist
    }

    suspend fun deletePlaylist(playlistId: String) = withContext(Dispatchers.IO) {
        apiService.deletePlaylist(playlistId)
        musicDao.deletePlaylist(playlistId)
        musicDao.clearPlaylistSongs(playlistId)
        clearPlaylistSyncCache(playlistId)
    }

    suspend fun updatePlaylistArtwork(playlistId: String, localUri: String?) = withContext(Dispatchers.IO) {
        val existingPlaylist = musicDao.getPlaylistById(playlistId)
        if (!localUri.isNullOrBlank()) {
            val uriString = localUri.trim()
            var imageBytes: ByteArray? = null
            var mimeType = "image/jpeg"

            if (uriString.startsWith("content://", ignoreCase = true) && context != null) {
                val uri = android.net.Uri.parse(uriString)
                mimeType = context.contentResolver.getType(uri) ?: "image/jpeg"
                imageBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } else {
                val filePath = if (uriString.startsWith("file://", ignoreCase = true)) {
                    uriString.removePrefix("file://")
                } else {
                    uriString
                }
                val file = java.io.File(filePath)
                if (file.exists() && file.isFile) {
                    imageBytes = file.readBytes()
                    mimeType = when (file.extension.lowercase()) {
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "jpg", "jpeg" -> "image/jpeg"
                        else -> throw java.io.IOException("Playlist covers must be JPEG, PNG, or WebP")
                    }
                }
            }

            if (imageBytes == null || imageBytes.isEmpty()) {
                throw java.io.IOException("Could not read image file or content URI: $localUri")
            }

            val mediaType = mimeType.toMediaTypeOrNull() ?: "image/jpeg".toMediaType()
            val requestBody = okhttp3.RequestBody.create(mediaType, imageBytes)
            val uploaded = apiService.uploadPlaylistCover(playlistId, requestBody)
            val freshUploaded = uploaded.copy(
                createdAt = existingPlaylist?.createdAt?.takeIf { it.isNotBlank() } ?: uploaded.createdAt
            )
            musicDao.insertPlaylist(freshUploaded.toEntity())
        } else {
            // Only clear the local artwork after the server confirms the change.
            val updatedRemote = apiService.deletePlaylistCover(playlistId).playlist
            val freshRemote = updatedRemote.copy(
                createdAt = existingPlaylist?.createdAt?.takeIf { it.isNotBlank() } ?: updatedRemote.createdAt
            )
            musicDao.insertPlaylist(freshRemote.toEntity())
        }
        clearPlaylistSyncCache(playlistId)
    }

    suspend fun addSongToPlaylist(playlistId: String, songId: String) = withContext(Dispatchers.IO) {
        apiService.addSongToPlaylist(playlistId, AddPlaylistSongRequest(songIds = listOf(songId.toLong())))
        val refreshResult = refreshPlaylistDetail(playlistId, force = true)
        if (refreshResult.isFailure) {
            Log.w(
                "MusicRepository",
                "Song $songId was added to playlist $playlistId, but its cached detail could not be refreshed",
                refreshResult.exceptionOrNull()
            )
        }
    }

    suspend fun addSongToPlaylistOptimistic(playlistId: String, songId: String) = withContext(Dispatchers.IO) {
        musicDao.insertPlaylistSongCrossRef(PlaylistSongCrossRef(playlistId, songId, orderIndex = 9999))
        try {
            addSongToPlaylist(playlistId, songId)
        } catch (e: Exception) {
            musicDao.removeSongFromPlaylist(playlistId, songId)
            throw e
        }
    }

    suspend fun removeSongFromPlaylist(playlistId: String, songId: String) = withContext(Dispatchers.IO) {
        apiService.removeSongFromPlaylist(playlistId, songId)
        musicDao.removeSongFromPlaylist(playlistId, songId)
        refreshPlaylistDetail(playlistId, force = true)
    }

    suspend fun sharePlaylist(playlistId: String, username: String, permission: String) = withContext(Dispatchers.IO) {
        // Yimzo shares playlists by user ID and has no per-collaborator permission levels.
        @Suppress("UNUSED_VARIABLE")
        val legacyPermission = permission
        val target = apiService.lookupUser(username.trim()).user
        val current = apiService.getPlaylistById(playlistId).sharedUserIds
        val updatedIds = (current + target.id).distinct()
        apiService.sharePlaylist(playlistId, SharePlaylistRequest(userIds = updatedIds))
        refreshPlaylistDetail(playlistId, force = true)
    }

    suspend fun getCollaborators(playlistId: String): List<Collaborator> = withContext(Dispatchers.IO) {
        apiService.getPlaylistById(playlistId).sharedUsers.map { shared ->
            Collaborator(
                id = shared.id.toString(),
                userId = shared.id.toString(),
                username = shared.username,
                permission = "view"
            )
        }
    }

    suspend fun revokeShare(playlistId: String, userId: String) = withContext(Dispatchers.IO) {
        val targetId = userId.toLongOrNull()
            ?: throw IllegalArgumentException("Collaborator ID must be numeric")
        val current = apiService.getPlaylistById(playlistId).sharedUserIds
        val updatedIds = current.filterNot { it == targetId }
        apiService.sharePlaylist(playlistId, SharePlaylistRequest(userIds = updatedIds))
        refreshPlaylistDetail(playlistId, force = true)
    }

    suspend fun refreshPlaylistDetail(playlistId: String, force: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        val trimmedId = playlistId.trim()
        if (trimmedId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Playlist ID is blank"))
        }

        if (!force && isPlaylistFresh(trimmedId)) {
            val localPl = musicDao.getPlaylistById(trimmedId)
            if (localPl != null) return@withContext Result.success(Unit)
        }

        try {
            val detail = apiService.getPlaylistById(trimmedId)
            val remotePlaylist = detail.playlist
            val songs = detail.songs

            val localPl = musicDao.getPlaylistById(trimmedId)
            val finalCover = remotePlaylist.coverUrl
            val playlistWithCorrectCount = remotePlaylist.copy(
                id = trimmedId,
                songCount = songs.size,
                rawCoverUrl = finalCover,
                createdAt = localPl?.createdAt?.takeIf { it.isNotBlank() } ?: remotePlaylist.createdAt
            )
            musicDao.insertPlaylist(playlistWithCorrectCount.toEntity())
            musicDao.safeSyncPlaylistSongs(trimmedId, songs.map { it.toEntity() }, remotePlaylist.songCount)
            markPlaylistSynced(trimmedId)
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("MusicRepository", "Failed to refresh playlist $trimmedId; keeping cached data", e)
            Result.failure(e)
        }
    }

    suspend fun resolveExternalTracks(query: String): List<com.example.data.models.ExternalTrack> = withContext(Dispatchers.IO) {
        try {
            val response = apiService.resolveDownloader(com.example.data.models.DownloaderResolveRequest(query = query))
            response.tracks
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.e("MusicRepository", "Failed to resolve external tracks for query '$query': ${e.message}", e)
            emptyList()
        }
    }

    suspend fun startDownload(libraryId: String, tracks: List<com.example.data.models.ExternalTrack>): com.example.data.models.DownloaderStartResponse = withContext(Dispatchers.IO) {
        val numericLibraryId = libraryId.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
        if (libraryId.isNotBlank() && numericLibraryId == null) {
            throw IllegalArgumentException("Yimzo library ID must be numeric")
        }
        apiService.startDownload(com.example.data.models.DownloaderStartRequest(libraryId = numericLibraryId, tracks = tracks))
    }

    suspend fun getDownloadJob(jobId: String): com.example.data.models.DownloaderJobResponse = withContext(Dispatchers.IO) {
        apiService.getDownloadJobs().jobs.firstOrNull { it.id == jobId }
            ?: throw IOException("Download job $jobId was not found in the current user's job list")
    }

    suspend fun cancelDownloadJob(jobId: String): Map<String, Any> = withContext(Dispatchers.IO) {
        apiService.cancelDownloadJob(jobId)
    }

    fun searchFlow(query: String): Flow<SearchResult> {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return kotlinx.coroutines.flow.flowOf(SearchResult())

        val remoteSearch: Flow<SearchResult?> = flow {
            emit(
                try {
                    if (cleanQuery.length < 2) null else {
                        val cacheKey = cleanQuery.lowercase()
                        synchronized(instantSearchCacheLock) { instantSearchCache[cacheKey] } ?: run {
                            val suggestions = apiService.searchInstant(cleanQuery, limit = 8).items
                            val result = SearchResult(
                                songs = suggestions.filter { it.type == "song" }.map { suggestion ->
                                    Song(
                                        id = suggestion.id,
                                        title = suggestion.title,
                                        artist = suggestion.subtitle,
                                        explicitArtworkUrl = suggestion.artworkUrl
                                    )
                                },
                                artists = suggestions.filter { it.type == "artist" }.map { suggestion ->
                                    Artist(
                                        id = suggestion.id,
                                        name = suggestion.title,
                                        explicitArtworkUrl = suggestion.artworkUrl
                                    )
                                },
                                albums = suggestions.filter { it.type == "album" }.map { suggestion ->
                                    Album(
                                        id = suggestion.id,
                                        title = suggestion.title,
                                        artist = suggestion.subtitle,
                                        explicitArtworkUrl = suggestion.artworkUrl
                                    )
                                }
                            )
                            synchronized(instantSearchCacheLock) { instantSearchCache[cacheKey] = result }
                            result
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w("MusicRepository", "Remote instant search failed; using local cache", error)
                    null
                }
            )
        }

        val externalSearch: Flow<List<com.example.data.models.ExternalTrack>> = flow {
            emit(
                try {
                    resolveExternalTracks(cleanQuery)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("MusicRepository", "External song search failed; using local results", e)
                    emptyList()
                }
            )
        }

        return combine(
            rawAllSongs,
            allAlbums,
            allArtists,
            allPlaylists,
            remoteSearch,
            externalSearch
        ) { args: Array<Any?> ->
            val songs = args[0] as List<Song>
            val albums = args[1] as List<Album>
            val artists = args[2] as List<Artist>
            val playlists = args[3] as List<Playlist>
            val remote = args[4] as SearchResult?
            @Suppress("UNCHECKED_CAST")
            val external = args[5] as List<com.example.data.models.ExternalTrack>

            val localMatches = songs.filter { SearchUtils.matchesSong(it, cleanQuery) }
            val allSongMatches = (localMatches + remote?.songs.orEmpty())
                .distinctBy { it.id.trim() }
            val matchingSongs = SearchUtils.sortSongsByRelevance(allSongMatches, cleanQuery)

            // Keep distinct album/edition/duration variants visible while hiding true duplicates.
            val filteredExternal = external
                .filterNot { ext -> matchingSongs.any { song -> isSameExternalTrack(song, ext) } }
                .distinctBy { externalTrackIdentity(it) }

            val remoteArtists = remote?.artists.orEmpty()
            val remoteAlbums = remote?.albums.orEmpty()
            val remotePlaylists = remote?.playlists.orEmpty()
            val matchingArtists = (remoteArtists + artists.filter { SearchUtils.matchesArtist(it, cleanQuery) })
                .distinctBy { it.id }.sortedBy { it.name.lowercase() }
            val matchingAlbums = (remoteAlbums + albums.filter { SearchUtils.matchesAlbum(it, cleanQuery) })
                .distinctBy { it.id }.sortedBy { it.title.lowercase() }
            val matchingPlaylists = (remotePlaylists + playlists.filter { SearchUtils.matchesPlaylist(it, cleanQuery) })
                .distinctBy { it.id }.sortedBy { it.name.lowercase() }

            SearchResult(
                songs = matchingSongs,
                artists = matchingArtists,
                albums = matchingAlbums,
                playlists = matchingPlaylists,
                externalSongs = filteredExternal
            )
        }
    }

    suspend fun search(query: String): SearchResult = searchFlow(query).firstOrNull() ?: SearchResult()

    private suspend fun fallbackLocalSearch(query: String): SearchResult {
        return search(query)
    }

    suspend fun getLyricsForSong(
        song: Song,
        formatMode: LyricsFormatMode = LyricsFormatMode.ELRC,
        allowSongFallback: Boolean = true
    ): LyricsData = withContext(Dispatchers.IO) {
        val cleanSongId = song.id.trim()
        val otherFormat = if (formatMode == LyricsFormatMode.ELRC) {
            LyricsFormatMode.LRC
        } else {
            LyricsFormatMode.ELRC
        }

        suspend fun parseCached(format: LyricsFormatMode): LyricsData? {
            val cached = musicDao.getLyricResource(cleanSongId, format.name)
                ?.rawLyrics
                ?.takeIf { it.isNotBlank() }
                ?: return null
            val normalized = if (
                formatMode == LyricsFormatMode.LRC &&
                LyricsFormatUtils.hasWordTimingTags(cached)
            ) LyricsFormatUtils.convertElrcToLrc(cached) else cached
            val parsed = LyricsParser.parse(
                rawText = normalized,
                songId = cleanSongId,
                songDurationMs = song.durationMs,
                mode = formatMode
            )
            return parsed.takeIf { it.lines.isNotEmpty() }
        }

        parseCached(formatMode)?.let { return@withContext it }

        // Always retrieve both formats from Yimzo. Do not treat an LRC fallback as
        // an eLRC file or overwrite one format's cache with the other.
        var remoteLrc: String? = null
        var remoteElrc: String? = null
        try {
            val response = apiService.getLyrics(cleanSongId)
            remoteLrc = response.lrc?.takeIf { it.isNotBlank() }
            remoteElrc = response.elrc?.takeIf { it.isNotBlank() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("MusicRepository", "Failed to fetch lyrics for $cleanSongId; trying local lyric cache", e)
        }

        if (remoteElrc != null) {
            musicDao.insertLyricResource(
                LyricResourceEntity(
                    songId = cleanSongId,
                    format = LyricsFormatMode.ELRC.name,
                    rawLyrics = remoteElrc!!,
                    filePath = song.effectiveElrcPath ?: song.effectiveLrcPath
                )
            )
        }
        if (remoteLrc != null) {
            musicDao.insertLyricResource(
                LyricResourceEntity(
                    songId = cleanSongId,
                    format = LyricsFormatMode.LRC.name,
                    rawLyrics = remoteLrc!!,
                    filePath = song.effectiveLrcPath
                )
            )
        } else if (remoteElrc != null) {
            // eLRC can always be rendered as ordinary line-synchronised LRC.
            musicDao.insertLyricResource(
                LyricResourceEntity(
                    songId = cleanSongId,
                    format = LyricsFormatMode.LRC.name,
                    rawLyrics = LyricsFormatUtils.convertElrcToLrc(remoteElrc!!),
                    filePath = song.effectiveLrcPath ?: song.effectiveElrcPath
                )
            )
        }

        // If the server only has line-synced LRC, cache it under the eLRC
        // selection as a line-sync fallback too. The parser will not invent word
        // timestamps, and subsequent mode switches won't refetch the same file.
        if (remoteElrc == null && remoteLrc != null &&
            !LyricsFormatUtils.hasWordTimingTags(remoteLrc!!)
        ) {
            musicDao.insertLyricResource(
                LyricResourceEntity(
                    songId = cleanSongId,
                    format = LyricsFormatMode.ELRC.name,
                    rawLyrics = remoteLrc!!,
                    filePath = song.effectiveLrcPath
                )
            )
        }

        // If an older server has stored word timestamps in its LRC field, preserve
        // them as eLRC too while still producing a clean LRC representation.
        if (remoteElrc == null && remoteLrc != null &&
            LyricsFormatUtils.hasWordTimingTags(remoteLrc!!)
        ) {
            musicDao.insertLyricResource(
                LyricResourceEntity(
                    songId = cleanSongId,
                    format = LyricsFormatMode.ELRC.name,
                    rawLyrics = remoteLrc!!,
                    filePath = song.effectiveElrcPath ?: song.effectiveLrcPath
                )
            )
            musicDao.insertLyricResource(
                LyricResourceEntity(
                    songId = cleanSongId,
                    format = LyricsFormatMode.LRC.name,
                    rawLyrics = LyricsFormatUtils.convertElrcToLrc(remoteLrc!!),
                    filePath = song.effectiveLrcPath
                )
            )
        }

        val selectedRemote = selectLyricsContent(remoteLrc, remoteElrc, formatMode)
        val cachedFallback = if (selectedRemote.isNullOrBlank()) {
            musicDao.getLyricResource(cleanSongId, otherFormat.name)
                ?.rawLyrics
                ?.takeIf { it.isNotBlank() }
        } else null
        val fallbackText = if (!cachedFallback.isNullOrBlank()) {
            if (formatMode == LyricsFormatMode.LRC &&
                LyricsFormatUtils.hasWordTimingTags(cachedFallback)
            ) LyricsFormatUtils.convertElrcToLrc(cachedFallback) else cachedFallback
        } else {
            song.lyricsText.takeIf { allowSongFallback }
        }
        val rawTextToUse = selectedRemote?.takeIf { it.isNotBlank() } ?: fallbackText

        if (!rawTextToUse.isNullOrBlank()) {
            val hasWordTags = LyricsFormatUtils.hasWordTimingTags(rawTextToUse)
            if (hasWordTags) {
                musicDao.insertLyricResource(
                    LyricResourceEntity(
                        songId = cleanSongId,
                        format = LyricsFormatMode.ELRC.name,
                        rawLyrics = rawTextToUse,
                        filePath = song.effectiveElrcPath ?: song.effectiveLrcPath
                    )
                )
                if (remoteLrc == null) {
                    musicDao.insertLyricResource(
                        LyricResourceEntity(
                            songId = cleanSongId,
                            format = LyricsFormatMode.LRC.name,
                            rawLyrics = LyricsFormatUtils.convertElrcToLrc(rawTextToUse),
                            filePath = song.effectiveLrcPath
                        )
                    )
                }
            } else if (remoteLrc == null && remoteElrc == null) {
                musicDao.insertLyricResource(
                    LyricResourceEntity(
                        songId = cleanSongId,
                        format = LyricsFormatMode.LRC.name,
                        rawLyrics = rawTextToUse,
                        filePath = song.effectiveLrcPath
                    )
                )
            }

            return@withContext LyricsParser.parse(
                rawText = rawTextToUse,
                songId = cleanSongId,
                songDurationMs = song.durationMs,
                mode = formatMode
            )
        }

        LyricsParser.parse(
            rawText = "",
            songId = cleanSongId,
            songDurationMs = song.durationMs,
            mode = formatMode
        )
    }


    suspend fun getLyricsText(songId: String): String = withContext(Dispatchers.IO) {
        try {
            val response = apiService.getLyrics(songId)
            return@withContext response.lrc ?: response.elrc.orEmpty()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("MusicRepository", "Failed to fetch lyrics text for $songId", e)
            ""
        }
    }

    suspend fun updateLyrics(songId: String, lrcText: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            apiService.saveLyrics(
                songId,
                com.example.data.models.SaveLyricsRequest(format = "lrc", content = lrcText)
            )
            musicDao.deleteAllLyricResourcesForSong(songId.trim())
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteLrc(songId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            apiService.deleteLrc(songId)
            musicDao.deleteAllLyricResourcesForSong(songId.trim())
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteSong(songId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            apiService.deleteSong(songId)
            musicDao.deleteSongById(songId.trim())
            musicDao.deleteAllLyricResourcesForSong(songId.trim())
            musicDao.cleanOrphanPlaylistSongs()
            musicDao.cleanOrphanPlayHistory()
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getLyricsOffset(songId: String, format: String = "lrc"): Long? = withContext(Dispatchers.IO) {
        try {
            val response = apiService.getLyrics(songId)
            if (format.equals("elrc", ignoreCase = true)) response.elrcOffsetMs else response.lrcOffsetMs
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("MusicRepository", "Failed to fetch lyric offset for $songId", e)
            null
        }
    }

    suspend fun updateLyricsOffset(songId: String, offsetMs: Long, format: String = "lrc"): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            apiService.updateLyricsOffset(
                songId,
                com.example.data.models.UpdateLyricsOffsetRequest(format = format.lowercase(), offsetMs = offsetMs)
            )
            musicDao.updateSongLyricOffset(songId.trim(), offsetMs)
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fetch the complete Yimzo catalogue using its bounded limit/offset contract.
     * A partial or inconsistent sequence is never treated as a complete sync,
     * so an interrupted page fetch cannot cause cached songs to be deleted.
     */
    /** Fetch only the signed-in user's favourites; this is a bounded subset, not a full catalogue sync. */
    private suspend fun fetchFavoriteSongs(): List<Song>? {
        val collected = mutableListOf<Song>()
        var cursor: String? = null
        var expectedTotal: Int? = null
        try {
            do {
                val page = apiService.getSongs(limit = 500, cursor = cursor, favoritesOnly = true)
                if (expectedTotal == null) expectedTotal = page.total
                if (page.total != expectedTotal) return null
                collected.addAll(page.items)
                cursor = page.nextCursor
                if (page.items.isEmpty() && cursor != null) return null
            } while (cursor != null)
            if (collected.distinctBy { it.id.trim() }.size != (expectedTotal ?: 0)) return null
            return collected.distinctBy { it.id.trim() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("MusicRepository", "Failed to fetch favourite tracks; retaining cached favourites", error)
            return null
        }
    }

    suspend fun syncWithBackend(): Result<Unit> = withContext(Dispatchers.IO) {
        // Remember-Me-off sessions live only in AuthRepository's in-memory state.
        // Resolve the active token through the same provider used by OkHttp.
        val token = activeTokenProvider?.invoke()?.takeIf { it.isNotBlank() }
            ?: preferencesManager?.authTokenFlow?.firstOrNull()?.takeIf { it.isNotBlank() }
        if (preferencesManager != null && token.isNullOrBlank()) {
            Log.i("MusicRepository", "Skipping backend sync because user is not authenticated.")
            return@withContext Result.success(Unit)
        }
        try {
            // Concurrent execution of independent network requests using structured concurrency
            val (remoteSongs, isCompleteSync, remoteFavorites, remoteAlbums, remoteArtists, remotePlaylists) = coroutineScope {
                // Do not download the complete song catalogue into Room. Browsing and search
                // are served by pagedSongs() and searchInstant(); Room remains a small cache.
                // The main catalogue is intentionally not synced into Room.
                val songsResult = Pair<List<Song>?, Boolean>(null, false)
                val favoritesDeferred = async { fetchFavoriteSongs() }
                // Album and artist metadata is browsed through Paging 3 directly
                // from Yimzo. Never download either complete catalogue into Room.
                val albumsDeferred = async<List<Album>?> { null }
                val artistsDeferred = async<List<Artist>?> { null }
                val playlistsDeferred = async {
                    try {
                        apiService.getPlaylists().playlists
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        Log.w("MusicRepository", "Failed to fetch remote playlists; retaining local cache", e)
                        null
                    }
                }

                SyncBatch(
                    remoteSongs = songsResult.first,
                    isCompleteSync = songsResult.second,
                    remoteFavorites = favoritesDeferred.await(),
                    remoteAlbums = albumsDeferred.await(),
                    remoteArtists = artistsDeferred.await(),
                    remotePlaylists = playlistsDeferred.await()
                )
            }

            // 1. Process and persist songs
            if (remoteSongs != null) {
                val cleanSongs = remoteSongs
                    .filter { it.id.isNotBlank() }
                    .distinctBy { it.id.trim() }

                if (cleanSongs.isNotEmpty()) {
                    musicDao.upsertSongs(cleanSongs.map { it.toEntity() })
                    if (isCompleteSync) {
                        val validIds = cleanSongs.map { it.id.trim() }
                        musicDao.deleteStaleSongs(validIds)
                        musicDao.cleanOrphanPlaylistSongs()
                        musicDao.cleanOrphanPlayHistory()
                    }
                } else {
                    // An empty response is ambiguous (including malformed/filtered server data).
                    // Never erase a previously cached library solely because this sync is empty.
                    Log.w("MusicRepository", "Song sync returned no valid songs; preserving the local library")
                }
            }

            // 2. Process and persist favorites
            // A successful empty response means there are no favorites. A null
            // response means the endpoint failed, so retain the current local state.
            if (remoteFavorites != null) {
                val cleanFavorites = remoteFavorites.filter { it.id.isNotBlank() }.distinctBy { it.id.trim() }
                if (cleanFavorites.isNotEmpty()) musicDao.upsertSongs(cleanFavorites.map { it.toEntity() })
                musicDao.replaceFavorites(cleanFavorites.map { it.id.trim() })
            }

            // 3. Process and persist albums
            if (remoteAlbums != null) {
                val cleanAlbums = remoteAlbums.filter { it.id.isNotBlank() }.distinctBy { it.id.trim() }
                if (cleanAlbums.isNotEmpty()) {
                    musicDao.insertAlbums(cleanAlbums.map { it.toEntity() })
                    musicDao.deleteStaleAlbums(cleanAlbums.map { it.id.trim() })
                } else if (remoteSongs != null && remoteSongs.isNotEmpty()) {
                    val derived = deriveAlbumsFromSongs(remoteSongs)
                    if (derived.isNotEmpty()) {
                        musicDao.insertAlbums(derived.map { it.toEntity() })
                        musicDao.deleteStaleAlbums(derived.map { it.id.trim() })
                    }
                }
            }

            // 4. Process and persist artists
            if (remoteArtists != null) {
                val cleanArtists = remoteArtists.filter { it.id.isNotBlank() }.distinctBy { it.id.trim() }
                if (cleanArtists.isNotEmpty()) {
                    musicDao.insertArtists(cleanArtists.map { it.toEntity() })
                    musicDao.deleteStaleArtists(cleanArtists.map { it.id.trim() })
                } else if (remoteSongs != null && remoteSongs.isNotEmpty()) {
                    val derived = deriveArtistsFromSongs(remoteSongs)
                    if (derived.isNotEmpty()) {
                        musicDao.insertArtists(derived.map { it.toEntity() })
                        musicDao.deleteStaleArtists(derived.map { it.id.trim() })
                    }
                }
            }

            // 5. Process and persist playlists (dependency on getPlaylists strictly preserved)
            var playlistDetailFailures = 0
            if (remotePlaylists != null) {
                val validIds = remotePlaylists.map { it.id.trim() }.filter { it.isNotBlank() }
                musicDao.deleteStalePlaylists(validIds)
                for (pl in remotePlaylists) {
                    val localPl = musicDao.getPlaylistById(pl.id.trim())
                    val finalCover = pl.coverUrl
                    val plToInsert = pl.copy(
                        id = pl.id.trim(),
                        rawCoverUrl = finalCover,
                        createdAt = localPl?.createdAt?.takeIf { it.isNotBlank() } ?: pl.createdAt
                    )
                    musicDao.insertPlaylist(plToInsert.toEntity())
                    if (pl.songs.isNotEmpty()) {
                        musicDao.safeSyncPlaylistSongs(pl.id.trim(), pl.songs.map { it.toEntity() })
                        markPlaylistSynced(pl.id.trim())
                    } else {
                        try {
                            val plSongs = apiService.getPlaylistById(pl.id.trim()).songs
                            musicDao.safeSyncPlaylistSongs(pl.id.trim(), plSongs.map { it.toEntity() })
                            markPlaylistSynced(pl.id.trim())
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            playlistDetailFailures++
                            // Keep the existing cached playlist tracks when a refresh fails,
                            // but make the failure visible for diagnosis.
                            Log.w(
                                "MusicRepository",
                                "Failed to refresh songs for playlist ${pl.id.trim()}; keeping cached playlist data",
                                e
                            )
                        }
                    }
                }
            }

            val failedEndpoints = buildList {
                // The main song catalogue is deliberately server-paged and is not a sync endpoint.
                if (remoteFavorites == null) add("favorites")
                if (remotePlaylists == null) add("playlists")
                if (playlistDetailFailures > 0) add("playlist tracks")
            }
            if (failedEndpoints.isNotEmpty()) {
                Result.failure(
                    java.io.IOException("Sync incomplete: failed to refresh ${failedEndpoints.joinToString()}")
                )
            } else {
                Result.success(Unit)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun clearLocalCache() = withContext(Dispatchers.IO) {
        try {
            musicDao.clearLocalLibraryData()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.e("MusicRepository", "Failed to clear local DB cache on logout: ${e.message}", e)
        } finally {
            clearPlaylistSyncCache()
        }
    }

    companion object {
        const val PLAYLIST_FRESHNESS_WINDOW_MS = 5 * 60 * 1000L // 5 minutes

        private fun normalizeTrackIdentityPart(value: String): String =
            value.trim().lowercase().replace(Regex("\\s+"), " ")

        fun externalTrackIdentity(track: com.example.data.models.ExternalTrack): String {
            val base = "${normalizeTrackIdentityPart(track.title)}|${normalizeTrackIdentityPart(track.artist)}"
            val album = normalizeTrackIdentityPart(track.album)
            return buildString {
                append(base)
                if (album.isNotBlank() || track.durationSeconds > 0L) {
                    append("|")
                    append(album)
                    append("|")
                    append(track.durationSeconds.coerceAtLeast(0L))
                }
            }
        }

        fun isSameExternalTrack(
            song: Song,
            track: com.example.data.models.ExternalTrack
        ): Boolean {
            if (normalizeTrackIdentityPart(song.title) != normalizeTrackIdentityPart(track.title)) return false
            if (normalizeTrackIdentityPart(song.artist) != normalizeTrackIdentityPart(track.artist)) return false

            val songAlbum = normalizeTrackIdentityPart(song.album)
            val externalAlbum = normalizeTrackIdentityPart(track.album)
            if (songAlbum.isNotBlank() && externalAlbum.isNotBlank() && songAlbum != externalAlbum) return false

            if (song.durationSeconds > 0L && track.durationSeconds > 0L &&
                kotlin.math.abs(song.durationSeconds - track.durationSeconds) > 3L
            ) return false

            return true
        }

        private fun splitArtistNames(rawArtist: String): List<String> {
            if (rawArtist.isBlank()) return emptyList()

            // Keep ampersands intact: they are part of many real band names (e.g.
            // Simon & Garfunkel and Earth, Wind & Fire). When an ampersand is
            // present, also preserve commas because they may be part of that name.
            // Explicit collaboration markers remain safe delimiters.
            val separators = if (rawArtist.contains('&')) {
                Regex("(?i)[;/]|\\s+(?:feat\\.?|ft\\.?|featuring|vs\\.?|with)\\s+")
            } else {
                Regex("(?i)[;,/]|\\s+(?:feat\\.?|ft\\.?|featuring|vs\\.?|with)\\s+")
            }
            return rawArtist
                .split(separators)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }
        }

        fun parseArtists(rawArtist: String): Set<String> =
            splitArtistNames(rawArtist).map { it.lowercase() }.toSet()

        fun cleanSongTitle(title: String): String {
            if (title.isBlank()) return ""
            var cleaned = title
            // Strip file extension if present
            cleaned = cleaned.replace(Regex("(?i)\\.(?:mp3|flac|wav|m4a|aac|ogg|opus|wma)$"), "")

            // 1. Remove bracketed / parenthesized instrumental or karaoke tags
            cleaned = cleaned.replace(
                Regex("(?i)\\s*[\\[\\(](?:official\\s+)?(?:instrumental\\s+version|version\\s+instrumental|instrumental\\s+audio|instrumental\\s+track|instrumental\\s+mix|instrumental|karaoke\\s+version|karaoke|backing\\s+track|off\\s+vocal|vocal\\s+off|inst\\.|inst)[\\]\\)]"),                ""
            )
            // 2. Remove dash separated instrumental or karaoke tags
            cleaned = cleaned.replace(
                Regex("(?i)\\s*-\\s*(?:official\\s+)?(?:instrumental\\s+version|version\\s+instrumental|instrumental\\s+audio|instrumental\\s+track|instrumental\\s+mix|instrumental|karaoke\\s+version|karaoke|backing\\s+track|off\\s+vocal|vocal\\s+off|inst\\.|inst)"),
                ""
            )
            // 3. Remove trailing instrumental tags
            cleaned = cleaned.replace(
                Regex("(?i)\\s+(?:official\\s+)?(?:instrumental\\s+version|version\\s+instrumental|instrumental\\s+audio|instrumental\\s+track|instrumental\\s+mix|instrumental|karaoke\\s+version|karaoke|backing\\s+track|off\\s+vocal|vocal\\s+off|inst\\.|inst)$"),
                ""
            )
            return cleaned.replace(Regex("\\s+"), " ").trim().lowercase()
        }

        fun cleanAlbumTitle(album: String): String {
            if (album.isBlank()) return ""
            var cleaned = cleanSongTitle(album)
            cleaned = cleaned
                .replace(Regex("(?i)\\s*[\\[\\(]single[\\]\\)]"), "")
                .replace(Regex("(?i)\\s*-\\s*single"), "")
                .replace(Regex("(?i)\\s+single$"), "")
                .trim()
            return cleaned
        }

        fun extractBaseFilename(path: String?): String {
            if (path.isNullOrBlank()) return ""
            val name = path.substringAfterLast('/').substringAfterLast('\\')
            return cleanSongTitle(name)
        }

        fun isTitleMatching(title1: String, title2: String): Boolean {
            val t1 = cleanSongTitle(title1)
            val t2 = cleanSongTitle(title2)
            if (t1.isBlank() || t2.isBlank()) return false
            if (t1 == t2) return true

            val sub1 = t1.substringAfterLast(" - ").trim()
            val sub2 = t2.substringAfterLast(" - ").trim()
            if (sub1.isNotBlank() && (sub1 == t2 || sub1 == sub2)) return true
            if (sub2.isNotBlank() && (sub2 == t1 || sub2 == sub1)) return true

            return false
        }

        fun isArtistsMatching(mainArtists: Set<String>, candArtists: Set<String>): Boolean {
            if (mainArtists.isEmpty() || candArtists.isEmpty()) return true
            if (mainArtists == candArtists) return true
            if (mainArtists.intersect(candArtists).isNotEmpty()) return true
            return mainArtists.any { m ->
                candArtists.any { c ->
                    m == c || (m.length > 3 && c.contains(m)) || (c.length > 3 && m.contains(c))
                }
            }
        }

        fun isAlbumsMatching(mainAlbum: String, candAlbum: String): Boolean {
            val cleanMain = cleanAlbumTitle(mainAlbum)
            val cleanCand = cleanAlbumTitle(candAlbum)
            if (cleanMain.isBlank() || cleanCand.isBlank()) return true
            if (cleanMain == "singles" || cleanCand == "singles" || cleanMain == "unknown" || cleanCand == "unknown") return true
            if (cleanCand.contains("instrumental") || cleanCand == "instrumentals") return true
            if (cleanMain == cleanCand) return true
            if (cleanMain.contains(cleanCand) || cleanCand.contains(cleanMain)) return true
            return false
        }

        fun findMatchingInstrumental(mainSong: Song, allSongsList: List<Song>): Song? {
            if (allSongsList.isEmpty()) return null

            // 1. Explicit ID link
            if (!mainSong.instrumentalSongId.isNullOrBlank()) {
                val found = allSongsList.find { it.id == mainSong.instrumentalSongId }
                if (found != null) return found
            }
            val reverseFound = allSongsList.find { it.instrumentalSongId == mainSong.id && it.isInstrumentalTrack }
            if (reverseFound != null) return reverseFound

            val cleanMainTitle = cleanSongTitle(mainSong.title)
            val mainArtists = parseArtists(mainSong.artist)
            val mainBaseFile = extractBaseFilename(mainSong.mainAudioPath ?: mainSong.explicitAudioUrl)

            // 2. Exact match by audio filename stem (e.g. "Song.mp3" vs "Song [Instrumental].mp3")
            if (mainBaseFile.isNotBlank()) {
                val fileMatch = allSongsList.firstOrNull { candidate ->
                    if (candidate.id == mainSong.id) return@firstOrNull false
                    if (!candidate.isInstrumentalTrack) return@firstOrNull false
                    val candBaseFile = extractBaseFilename(candidate.mainAudioPath ?: candidate.explicitAudioUrl)
                    candBaseFile.isNotBlank() && (candBaseFile == mainBaseFile || isTitleMatching(mainBaseFile, candBaseFile))
                }
                if (fileMatch != null) return fileMatch
            }

            // 3. Match by Title & Artist
            if (cleanMainTitle.isBlank()) return null

            return allSongsList.firstOrNull { candidate ->
                if (candidate.id == mainSong.id) return@firstOrNull false
                if (!candidate.isInstrumentalTrack) return@firstOrNull false

                val candArtists = parseArtists(candidate.artist)
                val artistsMatch = isArtistsMatching(mainArtists, candArtists)
                if (!artistsMatch) return@firstOrNull false

                val cleanCandTitle = cleanSongTitle(candidate.title)
                val titlesMatch = isTitleMatching(cleanMainTitle, cleanCandTitle)
                if (!titlesMatch) return@firstOrNull false

                val albumsMatch = isAlbumsMatching(mainSong.album, candidate.album)
                albumsMatch
            }
        }

        fun findMatchingNormalSong(instrumentalSong: Song, allSongsList: List<Song>): Song? {
            if (allSongsList.isEmpty()) return null

            // 1. Explicit ID link
            if (!instrumentalSong.instrumentalSongId.isNullOrBlank()) {
                val found = allSongsList.find { it.id == instrumentalSong.instrumentalSongId }
                if (found != null && !found.isInstrumentalTrack) return found
            }
            val reverseFound = allSongsList.find { it.instrumentalSongId == instrumentalSong.id && !it.isInstrumentalTrack }
            if (reverseFound != null) return reverseFound

            val cleanInstTitle = cleanSongTitle(instrumentalSong.title)
            val instArtists = parseArtists(instrumentalSong.artist)
            val instBaseFile = extractBaseFilename(instrumentalSong.mainAudioPath ?: instrumentalSong.explicitAudioUrl)

            // 2. Exact match by audio filename stem
            if (instBaseFile.isNotBlank()) {
                val fileMatch = allSongsList.firstOrNull { candidate ->
                    if (candidate.id == instrumentalSong.id) return@firstOrNull false
                    if (candidate.isInstrumentalTrack) return@firstOrNull false
                    val candBaseFile = extractBaseFilename(candidate.mainAudioPath ?: candidate.explicitAudioUrl)
                    candBaseFile.isNotBlank() && (candBaseFile == instBaseFile || isTitleMatching(instBaseFile, candBaseFile))
                }
                if (fileMatch != null) return fileMatch
            }

            // 3. Match by Title & Artist
            if (cleanInstTitle.isBlank()) return null

            return allSongsList.firstOrNull { candidate ->
                if (candidate.id == instrumentalSong.id) return@firstOrNull false
                if (candidate.isInstrumentalTrack) return@firstOrNull false

                val candArtists = parseArtists(candidate.artist)
                val artistsMatch = isArtistsMatching(instArtists, candArtists)
                if (!artistsMatch) return@firstOrNull false

                val cleanCandTitle = cleanSongTitle(candidate.title)
                val titlesMatch = isTitleMatching(cleanInstTitle, cleanCandTitle)
                if (!titlesMatch) return@firstOrNull false

                val albumsMatch = isAlbumsMatching(instrumentalSong.album, candidate.album)
                albumsMatch
            }
        }

        fun deriveArtistsFromSongs(songs: List<Song>): List<Artist> {
            if (songs.isEmpty()) return emptyList()

            val artistMap = LinkedHashMap<String, MutableList<Song>>()
            val canonicalNames = mutableMapOf<String, String>()

            for (song in songs) {
                if (song.isInstrumentalTrack) continue
                val rawArtist = song.artist.trim()
                if (rawArtist.isNotBlank()) {
                    val individualArtists = splitArtistNames(rawArtist)
                    for (individual in individualArtists) {
                        val key = individual.lowercase()
                        artistMap.getOrPut(key) { mutableListOf() }.add(song)
                        canonicalNames.putIfAbsent(key, individual)
                    }
                }
            }

            return artistMap.map { (key, artistSongs) ->
                val canonicalName = canonicalNames[key] ?: key
                val artwork = artistSongs.firstNotNullOfOrNull { s ->
                    s.explicitArtworkUrl?.takeIf { it.isNotBlank() } ?: s.artworkUrl?.takeIf { it.isNotBlank() }
                }
                val genres = artistSongs.mapNotNull { it.genre?.trim() }.filter { it.isNotBlank() }.distinct()
                val artistId = "art_" + Math.abs(key.hashCode()).toString(16)

                Artist(
                    id = artistId,
                    name = canonicalName,
                    explicitAvatarUrl = artwork,
                    songCount = artistSongs.size,
                    genres = genres
                )
            }.sortedBy { it.name.lowercase() }
        }

        fun deriveAlbumsFromSongs(songs: List<Song>): List<Album> {
            if (songs.isEmpty()) return emptyList()

            val albumMap = LinkedHashMap<String, MutableList<Song>>()
            for (song in songs) {
                if (song.isInstrumentalTrack) continue
                val rawAlbum = song.album.trim()
                val albumKey = if (rawAlbum.isNotBlank()) {
                    rawAlbum.lowercase()
                } else {
                    "${song.title.trim().lowercase()}_single"
                }
                albumMap.getOrPut(albumKey) { mutableListOf() }.add(song)
            }

            return albumMap.map { (_, albumSongs) ->
                val firstSong = albumSongs.first()
                val hasAlbumName = firstSong.album.trim().isNotBlank()
                val canonicalTitle = if (hasAlbumName) {
                    albumSongs.firstNotNullOfOrNull { it.album.takeIf { a -> a.isNotBlank() } }?.trim() ?: firstSong.title
                } else {
                    "${firstSong.title.trim()} (Single)"
                }

                val distinctArtists = albumSongs.mapNotNull { it.artist.takeIf { a -> a.isNotBlank() }?.trim() }.distinct()
                val canonicalArtist = when {
                    distinctArtists.isEmpty() -> "Unknown Artist"
                    distinctArtists.size == 1 -> distinctArtists.first()
                    distinctArtists.size > 2 -> "Various Artists"
                    else -> distinctArtists.joinToString(", ")
                }

                val artwork = albumSongs.firstNotNullOfOrNull { s ->
                    s.explicitArtworkUrl?.takeIf { it.isNotBlank() } ?: s.artworkUrl?.takeIf { it.isNotBlank() }
                }

                val year = albumSongs.firstNotNullOfOrNull { it.year }
                val genre = albumSongs.firstNotNullOfOrNull { it.genre?.takeIf { g -> g.isNotBlank() } }
                val albumId = "alb_" + Math.abs((canonicalTitle.lowercase() + "_" + canonicalArtist.lowercase()).hashCode()).toString(16)

                Album(
                    id = albumId,
                    title = canonicalTitle,
                    artist = canonicalArtist,
                    explicitArtworkUrl = artwork,
                    year = year,
                    genre = genre,
                    songCount = albumSongs.size,
                    description = "${albumSongs.size} tracks"
                )
            }.sortedBy { it.title.lowercase() }
        }

        private fun mergeAlbums(primary: List<Album>, fallback: List<Album>): List<Album> {
            val map = LinkedHashMap<String, Album>()
            for (album in primary) {
                map[album.title.trim().lowercase()] = album
            }
            for (album in fallback) {
                val key = album.title.trim().lowercase()
                if (!map.containsKey(key)) {
                    map[key] = album
                }
            }
            return map.values.toList().sortedBy { it.title.lowercase() }
        }

        private fun mergeArtists(primary: List<Artist>, fallback: List<Artist>): List<Artist> {
            val map = LinkedHashMap<String, Artist>()
            for (artist in primary) {
                map[artist.name.trim().lowercase()] = artist
            }
            for (artist in fallback) {
                val key = artist.name.trim().lowercase()
                if (!map.containsKey(key)) {
                    map[key] = artist
                }
            }
            return map.values.toList().sortedBy { it.name.lowercase() }
        }
    }
}