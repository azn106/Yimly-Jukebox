package com.example.ui

import com.example.BuildConfig
import androidx.lifecycle.ViewModel
import androidx.paging.cachedIn
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.datastore.PreferencesManager
import com.example.data.models.Album
import com.example.data.models.Artist
import com.example.data.models.AuthState
import com.example.data.models.LyricsData
import com.example.data.models.LyricsDisplayConfig
import com.example.data.models.LyricsFormatMode
import com.example.data.models.Playlist
import com.example.data.models.SearchResult
import com.example.data.models.Song
import com.example.data.models.UserProfile
import com.example.data.repository.AuthRepository
import com.example.data.repository.MusicRepository
import com.example.playback.PlaybackClient
import com.example.playback.PlaybackInfo
import com.example.notifications.DownloadNotificationManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin

internal fun shouldRetryFailedDownload(
    trackStatus: String?,
    overallStatus: String?,
    hasAttemptedRetry: Boolean
): Boolean = !hasAttemptedRetry && (
    trackStatus.equals("failed", ignoreCase = true) ||
        overallStatus.equals("failed", ignoreCase = true)
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val musicRepository: MusicRepository,
    private val playbackClient: PlaybackClient,
    private val authRepository: AuthRepository,
    private val preferencesManager: PreferencesManager,
    private val downloadNotificationManager: DownloadNotificationManager
) : ViewModel() {

    // Auth & Profile
    val authState: StateFlow<AuthState> = authRepository.authStateFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AuthState.Unauthenticated())

    val userProfile: StateFlow<UserProfile?> = authState.map {
        if (it is AuthState.Authenticated) it.user else null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isAdmin: StateFlow<Boolean> = userProfile.map { profile ->
        profile?.isAdmin == true || profile?.role == "admin"
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    fun clearUiMessage() {
        _uiMessage.value = null
    }

    // Server URL & Preferences
    val serverUrl: StateFlow<String> = preferencesManager.serverUrlFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_SERVER_URL)

    val isOnline: StateFlow<Boolean> = musicRepository.networkConnectivityFlow()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val lyricsConfig: StateFlow<LyricsDisplayConfig> = preferencesManager.lyricsConfigFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, LyricsDisplayConfig())

    // Music Catalog Flows
    private val authenticatedSessionToken: Flow<String?> = authState
        .map { if (it is AuthState.Authenticated) it.token.takeIf { token -> token.isNotBlank() } else null }
        .distinctUntilChanged()

    private val catalogueSortState = MutableStateFlow("title")
    private val catalogueOrderState = MutableStateFlow("asc")
    private val catalogueRefreshVersion = MutableStateFlow(0L)
    val catalogueSort: StateFlow<String> = catalogueSortState.asStateFlow()
    val catalogueOrder: StateFlow<String> = catalogueOrderState.asStateFlow()

    val pagedSongs = combine(
        authenticatedSessionToken,
        catalogueSortState,
        catalogueOrderState,
        catalogueRefreshVersion
    ) { token, sort, order, _ ->
        if (token == null) null else sort to order
    }.flatMapLatest { params ->
        if (params == null) flowOf(androidx.paging.PagingData.empty())
        else musicRepository.pagedSongs(params.first, params.second)
    }.cachedIn(viewModelScope)

    val pagedAlbums = combine(authenticatedSessionToken, catalogueRefreshVersion) { token, _ -> token != null }
        .flatMapLatest { authenticated ->
            if (!authenticated) flowOf(androidx.paging.PagingData.empty())
            else musicRepository.pagedAlbums()
        }
        .cachedIn(viewModelScope)

    val pagedArtists = combine(authenticatedSessionToken, catalogueRefreshVersion) { token, _ -> token != null }
        .flatMapLatest { authenticated ->
            if (!authenticated) flowOf(androidx.paging.PagingData.empty())
            else musicRepository.pagedArtists()
        }
        .cachedIn(viewModelScope)

    fun refreshCatalogue() {
        catalogueRefreshVersion.value = catalogueRefreshVersion.value + 1L
        musicRepository.refreshCatalogue()
    }

    fun setCatalogueSort(sort: String, order: String = catalogueOrderState.value) {
        if (sort !in setOf("title", "artist", "album", "recent", "duration")) return
        if (order !in setOf("asc", "desc")) return
        catalogueSortState.value = sort
        catalogueOrderState.value = order
    }

    val allSongs: StateFlow<List<Song>> = musicRepository.allSongs
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val recentlyAddedSongs: StateFlow<List<Song>> = authenticatedSessionToken
        .flatMapLatest { token ->
            if (token == null) flowOf(emptyList())
            else musicRepository.recentlyAddedSongs
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val recentlyPlayedSongs: StateFlow<List<Song>> = musicRepository.recentlyPlayedSongs
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val favoriteSongs: StateFlow<List<Song>> = musicRepository.favoriteSongs
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val favoriteSongIds: StateFlow<Set<String>> = favoriteSongs
        .map { list -> list.mapTo(HashSet()) { it.id } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptySet())

    val allAlbums: StateFlow<List<Album>> = musicRepository.allAlbums
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val allArtists: StateFlow<List<Artist>> = musicRepository.allArtists
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val allPlaylists: StateFlow<List<Playlist>> = musicRepository.allPlaylists
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Playback
    val playbackInfo: StateFlow<PlaybackInfo> = combine(
        playbackClient.playbackState,
        playbackClient.progressState
    ) { state, progress ->
        PlaybackInfo(
            currentSong = state.currentSong,
            isPlaying = state.isPlaying,
            currentPositionMs = progress.currentPositionMs,
            durationMs = progress.durationMs,
            queue = state.queue,
            currentQueueIndex = state.currentQueueIndex,
            isShuffle = state.isShuffle,
            repeatMode = state.repeatMode,
            isBuffering = state.isBuffering,
            hasInstrumental = state.hasInstrumental,
            isInstrumental = state.isInstrumental,
            playbackSpeed = state.playbackSpeed
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackInfo())

    val playbackPositionMs: StateFlow<Long> = playbackClient.progressState
        .map { it.currentPositionMs }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    val lyricsPositionMs: StateFlow<Long> = playbackPositionMs

    fun setLyricsActive(active: Boolean) {
        playbackClient.setLyricsActive(active)
    }

    // Lyrics State
    private val _currentLyricsData = MutableStateFlow<LyricsData?>(null)
    val currentLyricsData: StateFlow<LyricsData?> = _currentLyricsData.asStateFlow()

    private val _currentSongOffset = MutableStateFlow(0L)
    val currentSongOffset: StateFlow<Long> = _currentSongOffset.asStateFlow()

    // Search
    val searchQuery = MutableStateFlow("")
    private val typedSearchResult = searchQuery
        .debounce(200)
        .distinctUntilChanged()
        .flatMapLatest { q ->
            if (q.isBlank()) flowOf(SearchResult()) else musicRepository.searchFlow(q)
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, SearchResult())
    private val submittedSearchQuery = MutableStateFlow("")
    val fullSearchQuery: StateFlow<String> = submittedSearchQuery.asStateFlow()
    val pagedSearchSongs = submittedSearchQuery
        .flatMapLatest { query ->
            if (query.isBlank()) flowOf(androidx.paging.PagingData.empty())
            else musicRepository.pagedSearchSongs(query)
        }
        .cachedIn(viewModelScope)
    private val submittedSearchResult = MutableStateFlow<Pair<String, SearchResult>?>(null)
    private val externalSearchResult = MutableStateFlow<Pair<String, List<com.example.data.models.ExternalTrack>>?>(null)
    private val _externalSearchLoading = MutableStateFlow(false)
    val externalSearchLoading: StateFlow<Boolean> = _externalSearchLoading.asStateFlow()
    private var externalSearchJob: Job? = null

    val searchResult: StateFlow<SearchResult> = combine(
        typedSearchResult,
        submittedSearchResult,
        searchQuery,
        externalSearchResult
    ) { typed, submitted, query, external ->
        val base = if (submitted?.first == query.trim()) submitted.second else typed
        base.copy(externalSongs = external?.takeIf { it.first == query.trim() }?.second.orEmpty())
    }.stateIn(viewModelScope, SharingStarted.Lazily, SearchResult())

    fun searchExternalTracks(query: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.length < 2) return
        externalSearchJob?.cancel()
        externalSearchJob = viewModelScope.launch {
            _externalSearchLoading.value = true
            try {
                val tracks = musicRepository.resolveExternalTracks(cleanQuery)
                externalSearchResult.value = cleanQuery to tracks
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiMessage.value = error.message ?: "External search failed"
                externalSearchResult.value = cleanQuery to emptyList()
            } finally {
                _externalSearchLoading.value = false
            }
        }
    }

    fun submitFullSearch(query: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.length < 2) return
        submittedSearchQuery.value = cleanQuery
    }

    // Downloader State
    private val downloadingTrackKeys = mutableSetOf<String>()
    private val activeDownloadJobs = mutableSetOf<Job>()
    private val activeDownloadJobsByKey = mutableMapOf<String, Job>()
    private val activeDownloadServerJobIds = mutableMapOf<String, String>()
    private val pendingDownloadCancellations = mutableSetOf<String>()
    private val retryingDownloadKeys = mutableSetOf<String>()
    private val completedTrackSongIdMap = mutableMapOf<String, String>()
    private val pendingPlaylistRequests = mutableMapOf<String, MutableList<String>>() // Key: track, Value: PlaylistIDs
    
    private val _completedTrackSongIds = MutableStateFlow<Map<String, String>>(emptyMap())
    val completedTrackSongIds: StateFlow<Map<String, String>> = _completedTrackSongIds.asStateFlow()

    private val _downloadProgressMap = MutableStateFlow<Map<String, Int>>(emptyMap())
    val downloadProgressMap: StateFlow<Map<String, Int>> = _downloadProgressMap.asStateFlow()

    private val _downloadStatusMap = MutableStateFlow<Map<String, String>>(emptyMap())
    val downloadStatusMap: StateFlow<Map<String, String>> = _downloadStatusMap.asStateFlow()

    private fun trackActiveDownloadJob(job: Job, key: String) {
        synchronized(activeDownloadJobs) {
            activeDownloadJobs.add(job)
            activeDownloadJobsByKey[key] = job
        }
        job.invokeOnCompletion {
            synchronized(activeDownloadJobs) {
                activeDownloadJobs.remove(job)
                if (activeDownloadJobsByKey[key] === job) activeDownloadJobsByKey.remove(key)
                activeDownloadServerJobIds.remove(key)
                pendingDownloadCancellations.remove(key)
                retryingDownloadKeys.remove(key)
            }
        }
    }

    /**
     * Starts a new Yimzo job. During a retry, the old job ID is detached first so
     * a concurrent user cancellation is remembered and applied to the new job.
     */
    private suspend fun startServerDownloadJob(
        key: String,
        libraryId: String,
        track: com.example.data.models.ExternalTrack,
        replacingFailedJob: Boolean = false
    ): String {
        if (replacingFailedJob) {
            val canRetry = synchronized(activeDownloadJobs) {
                if (_downloadStatusMap.value[key] == "Cancelling" || key in pendingDownloadCancellations) {
                    false
                } else {
                    retryingDownloadKeys.add(key)
                    activeDownloadServerJobIds.remove(key)
                    true
                }
            }
            if (!canRetry) throw kotlinx.coroutines.CancellationException("Download cancelled before retry")
        }

        try {
            val jobId = musicRepository.startDownload(libraryId, listOf(track)).jobId
            val cancelImmediately = synchronized(activeDownloadJobs) {
                retryingDownloadKeys.remove(key)
                activeDownloadServerJobIds[key] = jobId
                pendingDownloadCancellations.remove(key)
            }
            if (cancelImmediately) {
                _downloadStatusMap.value = _downloadStatusMap.value + (key to "Cancelling")
                try {
                    musicRepository.cancelDownloadJob(jobId)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _downloadStatusMap.value = _downloadStatusMap.value +
                        (key to "Failed: Could not cancel server download")
                    _uiMessage.value = "Could not cancel download: " + (error.message ?: "Unknown error")
                }
            }
            return jobId
        } catch (error: Exception) {
            synchronized(activeDownloadJobs) {
                retryingDownloadKeys.remove(key)
            }
            throw error
        }
    }

    /** Cancels the Yimzo job first; local polling remains alive until the server confirms cancellation. */
    fun cancelExternalDownload(track: com.example.data.models.ExternalTrack) {
        val key = MusicRepository.externalTrackIdentity(track)
        viewModelScope.launch {
            val serverJobId = synchronized(activeDownloadJobs) {
                if (key in retryingDownloadKeys) {
                    pendingDownloadCancellations.add(key)
                    _downloadStatusMap.value = _downloadStatusMap.value + (key to "Cancelling")
                    null
                } else {
                    val id = activeDownloadServerJobIds[key]
                    val hasActiveJob = activeDownloadJobsByKey[key] != null
                    if (id == null && hasActiveJob) pendingDownloadCancellations.add(key)
                    _downloadStatusMap.value = _downloadStatusMap.value +
                        (key to if (id == null && !hasActiveJob) "Cancelled" else "Cancelling")
                    id
                }
            }
            if (serverJobId == null) return@launch
            try {
                musicRepository.cancelDownloadJob(serverJobId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _downloadStatusMap.value = _downloadStatusMap.value +
                    (key to "Failed: Could not cancel server download")
                _uiMessage.value = "Could not cancel download: ${e.message ?: "Unknown error"}"
            }
        }
    }

    private suspend fun cancelActiveDownloads() {
        val serverJobIds = synchronized(activeDownloadJobs) { activeDownloadServerJobIds.values.toList() }
        serverJobIds.forEach { jobId ->
            try {
                musicRepository.cancelDownloadJob(jobId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("MainViewModel", "Failed to cancel Yimzo download job $jobId during shutdown", error)
            }
        }

        val jobs = synchronized(activeDownloadJobs) { activeDownloadJobs.toList() }
        jobs.forEach { it.cancel() }
        jobs.forEach { it.join() }
        synchronized(activeDownloadJobs) {
            activeDownloadJobs.removeAll(jobs.toSet())
            activeDownloadJobsByKey.clear()
            activeDownloadServerJobIds.clear()
            pendingDownloadCancellations.clear()
            retryingDownloadKeys.clear()
        }
        synchronized(downloadingTrackKeys) { downloadingTrackKeys.clear() }
        synchronized(pendingPlaylistRequests) { pendingPlaylistRequests.clear() }
    }

    internal var downloaderPollDelayMs: Long = 1500L
    internal var downloaderIndexingDelayMs: Long = 1500L

    fun getCompletedSongId(track: com.example.data.models.ExternalTrack): String? {
        val key = MusicRepository.externalTrackIdentity(track)
        val id = completedTrackSongIdMap[key]
        if (id != null && allSongs.value.any { it.id == id }) return id
        if (id != null) {
            completedTrackSongIdMap.remove(key)
            _completedTrackSongIds.value = _completedTrackSongIds.value - key
        }

        // Fallback to the currently observed library snapshot.
        val existing = allSongs.value.firstOrNull { MusicRepository.isSameExternalTrack(it, track) }
        if (existing != null) {
            completedTrackSongIdMap[key] = existing.id
            _completedTrackSongIds.value = _completedTrackSongIds.value + (key to existing.id)
        }
        return existing?.id
    }

    fun downloadExternalTrack(track: com.example.data.models.ExternalTrack, onComplete: ((String?) -> Unit)? = null) {
        val key = MusicRepository.externalTrackIdentity(track)

        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val existing = try {
                musicRepository.findRemoteSongForExternalTrack(track)
                    ?: allSongs.value.firstOrNull { MusicRepository.isSameExternalTrack(it, track) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.w("MainViewModel", "Remote duplicate check failed; checking the bounded local cache", e)
                allSongs.value.firstOrNull { MusicRepository.isSameExternalTrack(it, track) }
            }

            if (existing != null) {
                completedTrackSongIdMap[key] = existing.id
                _completedTrackSongIds.value = _completedTrackSongIds.value + (key to existing.id)
                _downloadStatusMap.value = _downloadStatusMap.value + (key to "Completed")
                _downloadProgressMap.value = _downloadProgressMap.value + (key to 100)
                processPendingPlaylistRequests(key, existing.id)
                onComplete?.invoke(existing.id)
                return@launch
            }

            synchronized(downloadingTrackKeys) {
                if (key in downloadingTrackKeys) return@launch
                downloadingTrackKeys.add(key)
            }

            try {
                _downloadStatusMap.value = _downloadStatusMap.value + (key to "Resolving library...")

                // Yimzo selects the default registered library when libraryId is omitted.
                val libraryId = ""
                _downloadStatusMap.value = _downloadStatusMap.value + (key to "Starting download...")
                var jobId = try {
                    startServerDownloadJob(key, libraryId, track)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    val message = "Failed: Download rejected"
                    _downloadStatusMap.value = _downloadStatusMap.value + (key to message)
                    _uiMessage.value = "Failed to start download: ${e.message ?: "Unknown error"}"
                    onComplete?.invoke(null)
                    return@launch
                }

                var isJobFinished = false
                var isDownloadSuccessful = false
                var failureReason: String? = null
                var pollCount = 0
                var consecutivePollFailures = 0
                var hasAttemptedRetry = false
                val maxPolls = 120
                val maxConsecutivePollFailures = 5
                val activeStatuses = setOf("queued", "pending", "downloading", "running", "searching", "tagging", "processing", "cancelling")

                while (!isJobFinished && pollCount < maxPolls) {
                    kotlinx.coroutines.delay(downloaderPollDelayMs)
                    pollCount++
                    try {
                        val job = musicRepository.getDownloadJob(jobId)
                        consecutivePollFailures = 0
                        val overallStatus = job.status.trim().lowercase()
                        val jobTrack = job.tracks.firstOrNull {
                            it.title.equals(track.title, ignoreCase = true) &&
                                it.artist.equals(track.artist, ignoreCase = true)
                        }
                        val trackStatus = jobTrack?.status?.trim()?.lowercase()?.let { if (it == "ready") "completed" else it }
                        val progress = jobTrack?.progress ?: if (overallStatus == "completed") 100 else 0
                        _downloadProgressMap.value = _downloadProgressMap.value + (key to progress.coerceIn(0, 100))
                        downloadNotificationManager.showDownloadNotification(key.hashCode(), track.title, progress.coerceIn(0, 100))

                        when {
                            trackStatus == "failed" || overallStatus == "failed" -> {
                                if (_downloadStatusMap.value[key] == "Cancelling") {
                                    isJobFinished = true
                                    failureReason = "Cancelled"
                                } else if (shouldRetryFailedDownload(trackStatus, overallStatus, hasAttemptedRetry)) {
                                    hasAttemptedRetry = true
                                    _downloadStatusMap.value = _downloadStatusMap.value + (key to "Retrying")
                                    _downloadProgressMap.value = _downloadProgressMap.value + (key to 0)
                                    downloadNotificationManager.showDownloadNotification(key.hashCode(), track.title, 0)
                                    try {
                                        jobId = startServerDownloadJob(
                                            key = key,
                                            libraryId = libraryId,
                                            track = track,
                                            replacingFailedJob = true
                                        )
                                        consecutivePollFailures = 0
                                        isJobFinished = false
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (retryError: Exception) {
                                        isJobFinished = true
                                        failureReason = "Failed: Retry rejected: ${retryError.message ?: "Unknown error"}"
                                    }
                                } else {
                                    isJobFinished = true
                                    failureReason = jobTrack?.error?.takeIf { it.isNotBlank() }?.let { "Failed: $it" } ?: "Failed: Job failed after retry"
                                }
                            }
                            trackStatus == "cancelled" || overallStatus == "cancelled" -> {
                                isJobFinished = true
                                failureReason = "Cancelled"
                            }
                            overallStatus == "completed" || trackStatus == "completed" -> {
                                isJobFinished = true
                                isDownloadSuccessful = true
                                _downloadProgressMap.value = _downloadProgressMap.value + (key to 100)
                                _downloadStatusMap.value = _downloadStatusMap.value + (key to "Completed")
                            }
                            overallStatus !in activeStatuses && (trackStatus == null || trackStatus !in activeStatuses) -> {
                                isJobFinished = true
                                failureReason = "Failed: Unexpected download status: ${overallStatus.ifBlank { "unknown" }}"
                            }
                            else -> {
                                _downloadStatusMap.value = _downloadStatusMap.value + (key to "Downloading")
                            }
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        consecutivePollFailures++
                        _downloadStatusMap.value = _downloadStatusMap.value +
                            (key to "Checking download status ($consecutivePollFailures/$maxConsecutivePollFailures)")
                        android.util.Log.w("MainViewModel", "Download status poll failed for job $jobId", e)
                        if (consecutivePollFailures >= maxConsecutivePollFailures) {
                            isJobFinished = true
                            failureReason = "Failed: Unable to check download status"
                        }
                    }
                }

                if (!isJobFinished && pollCount >= maxPolls) {
                    failureReason = "Failed: Download status timed out"
                }

                if (isDownloadSuccessful) {
                    syncAndIndexTrack(track, onComplete)
                } else {
                    val message = failureReason ?: "Failed: Download did not complete"
                    downloadNotificationManager.showDownloadNotification(key.hashCode(), track.title, 0, isFailed = true)
                    _downloadStatusMap.value = _downloadStatusMap.value + (key to message)
                    if (message.startsWith("Failed")) _uiMessage.value = message
                    onComplete?.invoke(null)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _downloadStatusMap.value = _downloadStatusMap.value + (key to "Cancelled")
                throw cancelled
            } catch (e: Exception) {
                val message = "Failed: ${e.message ?: "Unexpected download error"}"
                _downloadStatusMap.value = _downloadStatusMap.value + (key to message)
                _uiMessage.value = message
                onComplete?.invoke(null)
            } finally {
                val finalStatus = _downloadStatusMap.value[key].orEmpty()
                if (finalStatus.startsWith("Failed") ||
                    finalStatus.startsWith("Access denied") ||
                    finalStatus == "Cancelled"
                ) {
                    synchronized(pendingPlaylistRequests) {
                        pendingPlaylistRequests.remove(key)
                    }
                }
                synchronized(downloadingTrackKeys) {
                    downloadingTrackKeys.remove(key)
                }
            }
        }
        trackActiveDownloadJob(job, key)
        job.start()
    }

    private suspend fun processPendingPlaylistRequests(key: String, songId: String) {
        val pending = synchronized(pendingPlaylistRequests) {
            pendingPlaylistRequests.remove(key) ?: emptyList()
        }
        val failed = mutableListOf<String>()
        for (playlistId in pending) {
            try {
                musicRepository.addSongToPlaylist(playlistId, songId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                synchronized(pendingPlaylistRequests) {
                    val existing = pendingPlaylistRequests.getOrPut(key) { mutableListOf() }
                    pending.filterNot { it in existing }.forEach(existing::add)
                }
                throw cancelled
            } catch (e: Exception) {
                failed.add(playlistId)
                _uiMessage.value = "Failed to add song to playlist: ${e.message ?: "Unknown error"}"
            }
        }
        if (failed.isNotEmpty()) {
            synchronized(pendingPlaylistRequests) {
                val existing = pendingPlaylistRequests.getOrPut(key) { mutableListOf() }
                failed.filterNot { it in existing }.forEach(existing::add)
            }
        } else if (pending.isNotEmpty()) {
            _uiMessage.value = "Added song to playlist"
        }
    }

    fun registerPendingPlaylistAdd(track: com.example.data.models.ExternalTrack, playlistId: String) {
        val key = MusicRepository.externalTrackIdentity(track)
        viewModelScope.launch {
            try {
                val existingId = getCompletedSongId(track)
                    ?: musicRepository.findRemoteSongForExternalTrack(track)?.id
                if (existingId != null) {
                    completedTrackSongIdMap[key] = existingId
                    _completedTrackSongIds.value = _completedTrackSongIds.value + (key to existingId)
                    synchronized(pendingPlaylistRequests) {
                        val pending = pendingPlaylistRequests[key]
                        pending?.remove(playlistId)
                        if (pending.isNullOrEmpty()) pendingPlaylistRequests.remove(key)
                    }
                    musicRepository.addSongToPlaylist(playlistId, existingId)
                    _uiMessage.value = "Added to playlist"
                    return@launch
                }

                synchronized(pendingPlaylistRequests) {
                    val list = pendingPlaylistRequests.getOrPut(key) { mutableListOf() }
                    if (playlistId !in list) list.add(playlistId)
                }
                downloadExternalTrack(track)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = "Failed to add song to playlist: ${e.message ?: "Unknown error"}"
            }
        }
    }

    private suspend fun syncAndIndexTrack(
        track: com.example.data.models.ExternalTrack,
        onComplete: ((String?) -> Unit)?
    ) {
        val key = MusicRepository.externalTrackIdentity(track)
        _downloadStatusMap.value = _downloadStatusMap.value + (key to "Indexing...")

        var newlyIndexedId: String? = null
        var lastSyncError: Throwable? = null
        for (syncAttempt in 1..8) {
            kotlinx.coroutines.delay(downloaderIndexingDelayMs)
            val newSong = try {
                musicRepository.findRemoteSongForExternalTrack(track)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                lastSyncError = e
                android.util.Log.w("MainViewModel", "Remote catalogue lookup attempt $syncAttempt failed while indexing ${track.title}", e)
                null
            }

            if (newSong != null) {
                newlyIndexedId = newSong.id
                break
            }
        }

        if (newlyIndexedId != null) {
            refreshCatalogue()
            completedTrackSongIdMap[key] = newlyIndexedId
            _completedTrackSongIds.value = _completedTrackSongIds.value + (key to newlyIndexedId)
            _downloadStatusMap.value = _downloadStatusMap.value + (key to "Completed")
            downloadNotificationManager.showDownloadNotification(key.hashCode(), track.title, 100)
            processPendingPlaylistRequests(key, newlyIndexedId)
            onComplete?.invoke(newlyIndexedId)
        } else {
            _downloadStatusMap.value = _downloadStatusMap.value + (key to "Downloaded (Indexing pending)")
            downloadNotificationManager.showDownloadNotification(key.hashCode(), track.title, 99) // Show 99% or similar to indicate "almost done"
            if (lastSyncError != null) {
                _uiMessage.value = "Downloaded, but library indexing is still pending: ${lastSyncError.message ?: "Sync failed"}"
            }
            onComplete?.invoke(null)
        }
    }

    fun retryLibraryIndexing(track: com.example.data.models.ExternalTrack, onComplete: ((String?) -> Unit)? = null) {
        val key = MusicRepository.externalTrackIdentity(track)
        synchronized(downloadingTrackKeys) {
            if (key in downloadingTrackKeys) return
            downloadingTrackKeys.add(key)
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                syncAndIndexTrack(track, onComplete)
            } finally {
                synchronized(downloadingTrackKeys) {
                    downloadingTrackKeys.remove(key)
                }
            }
        }
        trackActiveDownloadJob(job, key)
        job.start()
    }



    private val songLrcOffsets = mutableMapOf<String, Long>()
    private val songElrcOffsets = mutableMapOf<String, Long>()

    init {
        // Observe current playing song and formatMode to load appropriate lyrics resource
        viewModelScope.launch {
            var lyricsJob: kotlinx.coroutines.Job? = null
            combine(
                playbackInfo.map { it.currentSong }.distinctUntilChanged(),
                lyricsConfig.map { it.formatMode }.distinctUntilChanged()
            ) { song, mode ->
                Pair(song, mode)
            }.collect { (song, mode) ->
                lyricsJob?.cancel()
                _currentLyricsData.value = null // Clear lyrics immediately to prevent stale state from previous track
                if (song != null) {
                    lyricsJob = launch {
                        _currentLyricsData.value = musicRepository.getLyricsForSong(song, mode)
                        if (mode == LyricsFormatMode.ELRC) {
                            val savedOffset = preferencesManager.getSongLyricsOffset(song.id, mode)
                            _currentSongOffset.value = savedOffset ?: songElrcOffsets[song.id] ?: lyricsConfig.value.elrcOffsetMs
                        } else {
                            val savedOffset = preferencesManager.getSongLyricsOffset(song.id, mode)
                            val serverOffset = if (savedOffset == null) musicRepository.getLyricsOffset(song.id) else null
                            _currentSongOffset.value = savedOffset
                                ?: songLrcOffsets[song.id]
                                ?: serverOffset
                                ?: song.lyricOffset
                                ?: lyricsConfig.value.lrcOffsetMs
                        }
                    }
                } else {
                    _currentLyricsData.value = null
                }
            }
        }
        
        // Observe auth state for automatic sync (paging flows react directly to authenticatedSessionToken)
        viewModelScope.launch {
            authenticatedSessionToken
                .collect { token ->
                    if (token != null) {
                        syncLibrary(refreshCatalogueOnSuccess = false)
                    }
                }
        }
    }

    // Auth Actions
    fun login(username: String, password: String, rememberMe: Boolean = true) {
        viewModelScope.launch {
            _isLoading.value = true
            _authError.value = null
            val result = authRepository.login(username, password, rememberMe)
            _isLoading.value = false
            result.onFailure {
                _authError.value = it.message ?: "Authentication failed. Check your credentials."
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            cancelActiveDownloads()
            cataloguePlaybackJob?.cancelAndJoin()
            syncJob?.cancelAndJoin()
            offsetUpdateJob?.cancelAndJoin()
            try {
                authRepository.logout()
            } finally {
                playbackClient.clearQueueAndStop()
                musicRepository.clearLocalCache()
                downloadNotificationManager.cancelAll()
                completedTrackSongIdMap.clear()
                _completedTrackSongIds.value = emptyMap()
                _downloadProgressMap.value = emptyMap()
                _downloadStatusMap.value = emptyMap()
            }
        }
    }

    // Playback Actions
    fun playSong(song: Song, playlist: List<Song> = listOf(song), startIndex: Int = -1) {
        playbackClient.playSong(song, playlist, startIndex)
    }

    fun togglePlayPause() {
        playbackClient.togglePlayPause()
    }

    fun next() {
        playbackClient.next()
    }

    fun previous() {
        playbackClient.previous()
    }

    fun seekTo(positionMs: Long) {
        playbackClient.seekTo(positionMs)
    }

    fun toggleShuffle() {
        playbackClient.toggleShuffle()
    }

    fun cycleRepeatMode() {
        playbackClient.cycleRepeatMode()
    }

    private val togglingSongIds = mutableSetOf<String>()

    fun toggleFavorite(songId: String) {
        synchronized(togglingSongIds) {
            if (songId in togglingSongIds) return
            togglingSongIds.add(songId)
        }
        viewModelScope.launch {
            try {
                val newFav = musicRepository.toggleFavorite(songId)
                playbackClient.updateFavoriteStatus(songId, newFav)
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to update favorite on server"
            } finally {
                synchronized(togglingSongIds) {
                    togglingSongIds.remove(songId)
                }
            }
        }
    }

    fun toggleInstrumental() {
        android.util.Log.d("INSTRUMENTAL_DEBUG", "MainViewModel.toggleInstrumental() called")
        playbackClient.toggleInstrumental()
    }

    fun addToQueue(song: Song) {
        playbackClient.addToQueue(song)
    }

    fun playNext(song: Song) {
        playbackClient.playNext(song)
    }

    fun removeFromQueue(index: Int) {
        playbackClient.removeFromQueue(index)
    }

    fun reorderQueue(fromIndex: Int, toIndex: Int) {
        playbackClient.reorderQueue(fromIndex, toIndex)
    }

    fun clearQueue() {
        playbackClient.clearUpcomingQueue()
    }

    fun playQueueItem(index: Int) {
        playbackClient.playQueueItem(index)
    }

    // Playlist Actions
    fun createPlaylist(name: String, description: String?, isPublic: Boolean = false, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                musicRepository.createPlaylist(name, description, isPublic)
                _uiMessage.value = "Playlist '$name' created"
                onComplete?.invoke()
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to create playlist"
            }
        }
    }

    fun updatePlaylist(playlistId: String, name: String, description: String?, isPublic: Boolean? = null, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                musicRepository.updatePlaylist(playlistId, name, description, isPublic)
                _uiMessage.value = "Playlist updated"
                onComplete?.invoke()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to update playlist"
            }
        }
    }

    fun updateArtwork(playlistId: String, uri: String) {
        viewModelScope.launch {
            try {
                musicRepository.updatePlaylistArtwork(playlistId, uri)
                val refreshResult = musicRepository.refreshPlaylistDetail(playlistId, force = true)
                _uiMessage.value = if (refreshResult.isSuccess) {
                    "Artwork updated"
                } else {
                    "Artwork updated, but playlist details could not be refreshed"
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to update artwork"
            }
        }
    }

    fun deletePlaylist(playlistId: String, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                musicRepository.deletePlaylist(playlistId)
                _uiMessage.value = "Playlist deleted"
                onComplete?.invoke()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to delete playlist"
            }
        }
    }

    fun addSongToPlaylist(playlistId: String, songId: String) {
        viewModelScope.launch {
            try {
                musicRepository.addSongToPlaylistOptimistic(playlistId, songId)
                _uiMessage.value = "Added to playlist"
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to add song to playlist"
            }
        }
    }

    fun createPlaylistAndAddSong(name: String, songId: String, description: String? = null, isPublic: Boolean = false) {
        viewModelScope.launch {
            try {
                val created = musicRepository.createPlaylist(name, description, isPublic)
                musicRepository.addSongToPlaylist(created.id, songId)
                _uiMessage.value = "Added to '$name'"
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to create playlist and add song"
            }
        }
    }

    fun createPlaylistAndAddExternalTrack(name: String, track: com.example.data.models.ExternalTrack, description: String? = null, isPublic: Boolean = false) {
        viewModelScope.launch {
            try {
                val created = musicRepository.createPlaylist(name, description, isPublic)
                registerPendingPlaylistAdd(track, created.id)
                _uiMessage.value = "Added to '$name'"
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to create playlist and add song"
            }
        }
    }

    fun removeSongFromPlaylist(playlistId: String, songId: String) {
        viewModelScope.launch {
            try {
                musicRepository.removeSongFromPlaylist(playlistId, songId)
                _uiMessage.value = "Removed from playlist"
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to remove song from playlist"
            }
        }
    }

    fun sharePlaylist(playlistId: String, username: String, permission: String, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                musicRepository.sharePlaylist(playlistId, username, permission)
                _uiMessage.value = "Shared playlist with $username"
                onComplete?.invoke()
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to share playlist"
            }
        }
    }

    fun getCollaborators(playlistId: String, onResult: (List<com.example.data.models.Collaborator>) -> Unit) {
        viewModelScope.launch {
            try {
                val collaborators = musicRepository.getCollaborators(playlistId)
                onResult(collaborators)
            } catch (e: Exception) {
                onResult(emptyList())
            }
        }
    }

    fun revokeShare(playlistId: String, userId: String, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                musicRepository.revokeShare(playlistId, userId)
                _uiMessage.value = "Access revoked"
                onComplete?.invoke()
            } catch (e: Exception) {
                _uiMessage.value = e.message ?: "Failed to revoke share"
            }
        }
    }

    fun refreshPlaylistDetail(playlistId: String, force: Boolean = false) {
        viewModelScope.launch {
            val result = musicRepository.refreshPlaylistDetail(playlistId, force)
            if (result.isFailure) {
                _uiMessage.value = "Couldn't refresh playlist; showing cached content: ${result.exceptionOrNull()?.message ?: "Unknown error"}"
            }
        }
    }

    fun forceRefreshPlaylistDetail(playlistId: String) {
        refreshPlaylistDetail(playlistId, force = true)
    }

    fun getSongsForAlbum(albumTitle: String) = musicRepository.getSongsByAlbum(albumTitle)
    fun getSongsForAlbumId(albumId: String) = musicRepository.getSongsByAlbumId(albumId)
    fun getSongsForArtistId(artistId: String) = musicRepository.getSongsByArtistId(artistId)

    fun pagedSongsForAlbumId(albumId: String) = musicRepository.pagedAlbumSongs(albumId)
    fun pagedSongsForArtistId(artistId: String) = musicRepository.pagedArtistSongs(artistId)

    fun playAlbumSong(song: Song, albumId: String) {
        viewModelScope.launch {
            try {
                val queue = musicRepository.getAllSongsByAlbumIdForPlayback(albumId)
                playCollectionQueue(song, queue)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiMessage.value = "Couldn't prepare the full album queue: ${error.message ?: "Unknown error"}"
            }
        }
    }

    fun playArtistSong(song: Song, artistId: String) {
        viewModelScope.launch {
            try {
                val queue = musicRepository.getAllSongsByArtistIdForPlayback(artistId)
                playCollectionQueue(song, queue)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiMessage.value = "Couldn't prepare the full artist queue: ${error.message ?: "Unknown error"}"
            }
        }
    }

    fun shuffleAlbum(albumId: String) {
        viewModelScope.launch {
            try {
                val queue = musicRepository.getAllSongsByAlbumIdForPlayback(albumId).shuffled()
                queue.firstOrNull()?.let { playbackClient.playSong(it, queue, 0) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiMessage.value = "Couldn't prepare the album shuffle: ${error.message ?: "Unknown error"}"
            }
        }
    }

    fun shuffleArtist(artistId: String) {
        viewModelScope.launch {
            try {
                val queue = musicRepository.getAllSongsByArtistIdForPlayback(artistId).shuffled()
                queue.firstOrNull()?.let { playbackClient.playSong(it, queue, 0) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiMessage.value = "Couldn't prepare the artist shuffle: ${error.message ?: "Unknown error"}"
            }
        }
    }

    private var cataloguePlaybackJob: Job? = null

    fun playAllSongs() {
        if (authState.value !is AuthState.Authenticated) return
        cataloguePlaybackJob?.cancel()
        cataloguePlaybackJob = viewModelScope.launch {
            _isLoading.value = true
            try {
                val queue = musicRepository.getAllSongsForPlayback(
                    sort = catalogueSortState.value,
                    order = catalogueOrderState.value
                )
                val firstSong = queue.firstOrNull()
                if (firstSong == null) {
                    _uiMessage.value = "No tracks found in library"
                } else {
                    playbackClient.playSong(firstSong, queue, 0)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiMessage.value = "Couldn't prepare all songs for playback: ${error.message ?: "Unknown error"}"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun shuffleAllSongs() {
        if (authState.value !is AuthState.Authenticated) return
        cataloguePlaybackJob?.cancel()
        cataloguePlaybackJob = viewModelScope.launch {
            _isLoading.value = true
            try {
                val queue = musicRepository.getAllSongsForPlayback(
                    sort = catalogueSortState.value,
                    order = catalogueOrderState.value
                ).shuffled()
                val firstSong = queue.firstOrNull()
                if (firstSong == null) {
                    _uiMessage.value = "No tracks found in library"
                } else {
                    playbackClient.playSong(firstSong, queue, 0)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiMessage.value = "Couldn't prepare shuffled playback: ${error.message ?: "Unknown error"}"
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun playCollectionQueue(song: Song, queue: List<Song>) {
        val startIndex = queue.indexOfFirst { it.id == song.id }
        if (startIndex < 0) {
            _uiMessage.value = "The selected track is no longer in this collection. Refresh and try again."
            return
        }
        playbackClient.playSong(song, queue, startIndex)
    }

    fun getSongsForArtist(artistName: String) = musicRepository.getSongsByArtist(artistName)

    fun getSongsForPlaylist(playlistId: String) = musicRepository.getSongsForPlaylist(playlistId)

    suspend fun getSongById(songId: String): Song? = musicRepository.getSongById(songId) ?: allSongs.value.firstOrNull { it.id == songId }

    // Lyrics Actions
    fun saveLyricsConfig(config: LyricsDisplayConfig) {
        viewModelScope.launch {
            preferencesManager.saveLyricsConfig(config)
        }
    }

    suspend fun getLyricsText(songId: String): String {
        return musicRepository.getLyricsText(songId)
    }

    fun updateLyrics(songId: String, lrcText: String, onResult: ((Result<Unit>) -> Unit)? = null) {
        viewModelScope.launch {
            val res = musicRepository.updateLyrics(songId, lrcText)
            if (res.isSuccess) {
                val current = playbackInfo.value.currentSong
                if (current?.id == songId) {
                    _currentLyricsData.value = musicRepository.getLyricsForSong(current, lyricsConfig.value.formatMode)
                }
                syncLibrary()
                _uiMessage.value = "Lyrics saved successfully"
            } else {
                val ex = res.exceptionOrNull()
                val msg = if (ex is retrofit2.HttpException && ex.code() == 403) {
                    "Access denied: Administrator privileges required."
                } else if (ex is retrofit2.HttpException && ex.code() == 404) {
                    "Song not found on server."
                } else {
                    "Failed to save lyrics: ${ex?.message ?: "Unknown error"}"
                }
                _uiMessage.value = msg
            }
            onResult?.invoke(res)
        }
    }

    fun deleteLrc(songId: String, onResult: ((Result<Unit>) -> Unit)? = null) {
        viewModelScope.launch {
            val res = musicRepository.deleteLrc(songId)
            if (res.isSuccess) {
                val current = playbackInfo.value.currentSong
                if (current?.id == songId) {
                    _currentLyricsData.value = musicRepository.getLyricsForSong(current, lyricsConfig.value.formatMode)
                }
                syncLibrary()
                _uiMessage.value = "LRC deleted successfully"
            } else {
                val ex = res.exceptionOrNull()
                val msg = if (ex is retrofit2.HttpException && ex.code() == 403) {
                    "Access denied: Administrator privileges required."
                } else if (ex is retrofit2.HttpException && ex.code() == 404) {
                    "Song not found on server."
                } else {
                    "Failed to delete LRC: ${ex?.message ?: "Unknown error"}"
                }
                _uiMessage.value = msg
            }
            onResult?.invoke(res)
        }
    }

    fun deleteSong(songId: String, onResult: ((Result<Unit>) -> Unit)? = null) {
        viewModelScope.launch {
            val res = musicRepository.deleteSong(songId)
            if (res.isSuccess) {
                playbackClient.removeSongFromQueue(songId)
                preferencesManager.clearSongLyricsOffsets(songId)
                completedTrackSongIdMap.entries.removeAll { it.value == songId }
                _completedTrackSongIds.value = _completedTrackSongIds.value.filterValues { it != songId }
                syncLibrary()
                _uiMessage.value = "Song deleted successfully"
            } else {
                val ex = res.exceptionOrNull()
                val msg = if (ex is retrofit2.HttpException && ex.code() == 403) {
                    "Access denied: Administrator privileges required."
                } else if (ex is retrofit2.HttpException && ex.code() == 404) {
                    "Song not found on server."
                } else {
                    "Failed to delete song: ${ex?.message ?: "Unknown error"}"
                }
                _uiMessage.value = msg
            }
            onResult?.invoke(res)
        }
    }

    private var offsetUpdateJob: kotlinx.coroutines.Job? = null

    fun setLyricsOffset(offsetMs: Long) {
        val songId = playbackInfo.value.currentSong?.id ?: return
        val mode = lyricsConfig.value.formatMode
        if (mode == LyricsFormatMode.ELRC) {
            songElrcOffsets[songId] = offsetMs
        } else {
            songLrcOffsets[songId] = offsetMs
        }
        _currentSongOffset.value = offsetMs

        offsetUpdateJob?.cancel()
        offsetUpdateJob = viewModelScope.launch {
            try {
                preferencesManager.setSongLyricsOffset(songId, mode, offsetMs)
                val isAdmin = userProfile.value?.isAdmin == true || userProfile.value?.role == "admin"
                if (isAdmin) {
                    val format = if (mode == LyricsFormatMode.ELRC) "elrc" else "lrc"
                    val result = musicRepository.updateLyricsOffset(songId, offsetMs, format)
                    if (result.isFailure) {
                        _uiMessage.value = "Offset saved on this device, but server sync failed: ${result.exceptionOrNull()?.message ?: "Unknown error"}"
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = "Failed to save lyrics offset: ${e.message ?: "Unknown error"}"
            }
        }
    }

    // Settings Actions
    fun updateServerUrl(url: String) {
        val cleanUrl = url.trim().trimEnd('/')
        val parsed = android.net.Uri.parse(cleanUrl)
        val validScheme = parsed.scheme.equals("https", ignoreCase = true) ||
            (BuildConfig.DEBUG && parsed.scheme.equals("http", ignoreCase = true))
        if (!validScheme || parsed.host.isNullOrBlank()) {
            _uiMessage.value = if (BuildConfig.DEBUG) {
                "Enter a valid HTTP or HTTPS server URL."
            } else {
                "Use a valid HTTPS server URL in release builds."
            }
            return
        }

        viewModelScope.launch {
            try {
                syncJob?.cancelAndJoin()
                preferencesManager.setServerUrl(cleanUrl)
                _uiMessage.value = "Server URL saved"
                syncLibrary(showResult = true)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiMessage.value = "Failed to save server URL: ${e.message ?: "Unknown error"}"
            }
        }
    }

    private var syncJob: kotlinx.coroutines.Job? = null

    fun onAppResumed() {
        if (authState.value !is AuthState.Authenticated) return
        musicRepository.refreshCatalogue()
        syncLibrary(showResult = false, refreshCatalogueOnSuccess = false)
    }

    fun syncLibrary(showResult: Boolean = false, refreshCatalogueOnSuccess: Boolean = true) {
        if (syncJob?.isActive == true) {
            if (showResult) _uiMessage.value = "Library sync is already running"
            return
        }
        syncJob = viewModelScope.launch {
            _isSyncing.value = true
            try {
                val result = musicRepository.syncWithBackend()
                if (result.isSuccess && refreshCatalogueOnSuccess) refreshCatalogue()
                if (showResult) {
                    _uiMessage.value = if (result.isSuccess) {
                        "Library refreshed; tracks load on demand"
                    } else {
                        "Library sync failed: ${result.exceptionOrNull()?.message ?: "Unknown error"}"
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (showResult) _uiMessage.value = "Library sync failed: ${e.message ?: "Unknown error"}"
            } finally {
                _isSyncing.value = false
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
    }
}

class MainViewModelFactory(
    private val musicRepository: MusicRepository,
    private val playbackClient: PlaybackClient,
    private val authRepository: AuthRepository,
    private val preferencesManager: PreferencesManager,
    private val downloadNotificationManager: DownloadNotificationManager
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
            return MainViewModel(
                musicRepository,
                playbackClient,
                authRepository,
                preferencesManager,
                downloadNotificationManager
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}