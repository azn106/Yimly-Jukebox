package com.example

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import org.robolectric.shadows.ShadowLooper
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.api.YimlyApiService
import com.example.data.datastore.AuthTokenHolder
import com.example.data.datastore.PreferencesManager
import com.example.data.db.SongEntity
import com.example.data.db.YimlyDatabase
import com.example.data.models.AddPlaylistSongRequest
import com.example.data.models.Album
import com.example.data.models.AlbumListResponse
import com.example.data.models.Artist
import com.example.data.models.ArtistListResponse
import com.example.data.models.AuthMeResponse
import com.example.data.models.AuthState
import com.example.data.models.CreatePlaylistRequest
import com.example.data.models.DownloaderJobsResponse
import com.example.data.models.DownloaderResolveRequest
import com.example.data.models.DownloaderResolveResponse
import com.example.data.models.DownloaderStartRequest
import com.example.data.models.DownloaderStartResponse
import com.example.data.models.FavoritesResponse
import com.example.data.models.InstantSearchResponse
import com.example.data.models.LoginRequest
import com.example.data.models.LoginResponse
import com.example.data.models.LyricsResponse
import com.example.data.models.Playlist
import com.example.data.models.PlaylistDetailResponse
import com.example.data.models.PlaylistListResponse
import com.example.data.models.PlaylistResponse
import com.example.data.models.SaveLyricsRequest
import com.example.data.models.SharePlaylistRequest
import com.example.data.models.Song
import com.example.data.models.SongPageResponse
import com.example.data.models.SongResponse
import com.example.data.models.StreamTicketResponse
import com.example.data.models.UpdateLyricsOffsetRequest
import com.example.data.models.UpdatePlaylistRequest
import com.example.data.models.UserLookupResponse
import com.example.data.models.UserProfile
import com.example.data.repository.AuthRepository
import com.example.data.repository.CataloguePagingSource
import com.example.data.repository.MusicRepository
import com.example.notifications.DownloadNotificationManager
import com.example.playback.PlaybackClient
import com.example.playback.PlaybackQueueHandoff
import com.example.ui.MainViewModel
import com.example.ui.home.HomeScreen
import com.example.ui.music.MusicLibraryScreen
import com.example.ui.theme.YimlyTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.RequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QaIssuesReconciliationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: YimlyDatabase
    private lateinit var preferencesManager: PreferencesManager
    private lateinit var repoScope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, YimlyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        preferencesManager = PreferencesManager(context)
        runBlocking { preferencesManager.clearAuthSession() }
        AuthTokenHolder.reset()
        PlaybackQueueHandoff.clear()
        repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        runBlocking { preferencesManager.clearAuthSession() }
        AuthTokenHolder.reset()
        PlaybackQueueHandoff.clear()
        repoScope.cancel()
        database.close()
    }

    private fun createViewModel(api: FakeYimlyApiService): Pair<MainViewModel, PlaybackClient> {
        val authRepo = AuthRepository(api, preferencesManager, repoScope)
        val musicRepo = MusicRepository(
            musicDao = database.musicDao(),
            apiService = api,
            coroutineScope = repoScope,
            context = context,
            preferencesManager = preferencesManager,
            activeTokenProvider = { authRepo.getActiveTokenSync() }
        )
        val playbackClient = PlaybackClient(context = context, autoConnect = false)
        val downloadNotifications = DownloadNotificationManager(context)
        val vm = MainViewModel(
            musicRepository = musicRepo,
            playbackClient = playbackClient,
            authRepository = authRepo,
            preferencesManager = preferencesManager,
            downloadNotificationManager = downloadNotifications
        )
        return vm to playbackClient
    }

    @Test
    fun issue1_unauthenticatedStartupEmitsEmptyPagingThenAuthLoadsCatalogueWithoutManualLoadMore() {
        val songs = (1..25).map { idx ->
            Song(
                id = idx.toString(),
                title = "Catalogue Song ${idx.toString().padStart(2, '0')}",
                artist = "Artist $idx",
                album = "Album $idx",
                durationSeconds = 180L
            )
        }
        val api = FakeYimlyApiService(allSongs = songs)
        val (vm, playbackClient) = createViewModel(api)
        try {
            composeTestRule.setContent {
                val pagedSongs = vm.pagedSongs.collectAsLazyPagingItems()
                val pagedAlbums = vm.pagedAlbums.collectAsLazyPagingItems()
                val pagedArtists = vm.pagedArtists.collectAsLazyPagingItems()
                YimlyTheme {
                    androidx.compose.foundation.lazy.LazyColumn {
                        items(pagedSongs.itemCount) { index ->
                            val song = pagedSongs[index]
                            if (song != null) {
                                androidx.compose.material3.Text(song.title)
                            }
                        }
                        item {
                            androidx.compose.material3.Text("ALBUMS:${pagedAlbums.itemCount}")
                            androidx.compose.material3.Text("ARTISTS:${pagedArtists.itemCount}")
                        }
                    }
                }
            }

            composeTestRule.waitForIdle()
            assertEquals("Unauthenticated startup must not query /api/songs", 0, api.songsRequestCount)
            assertEquals("Unauthenticated startup must not query /api/albums", 0, api.albumsRequestCount)
            assertEquals("Unauthenticated startup must not query /api/artists", 0, api.artistsRequestCount)

            vm.login("GPT", "testtest", rememberMe = true)

            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                ShadowLooper.idleMainLooper()
                vm.authState.value is AuthState.Authenticated && api.songsRequestCount > 0
            }

            composeTestRule.onNodeWithText("Catalogue Song 01").assertIsDisplayed()
            assertTrue("Paged albums must auto-load on authentication", api.albumsRequestCount > 0)
            assertTrue("Paged artists must auto-load on authentication", api.artistsRequestCount > 0)
        } finally {
            playbackClient.release()
        }
    }

    private fun awaitCondition(
        timeoutMs: Long = 5_000L,
        failureMessage: () -> String,
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(20)
        }
        ShadowLooper.idleMainLooper()
        assertTrue(failureMessage(), condition())
    }

    @Test
    fun issue1_cataloguePagingSourceSkipsAllInstrumentalPagesAutomatically() = runBlocking {
        val api = FakeYimlyApiService(
            allSongs = listOf(
                Song(id = "1", title = "Hit Song (Instrumental)", artist = "A", variant = "instrumental"),
                Song(id = "2", title = "Another (Karaoke)", artist = "A", isInstrumental = true),
                Song(id = "3", title = "Real Vocal Song", artist = "B", variant = "original")
            ),
            forcedPageSize = 2
        )

        val pagingSource = CataloguePagingSource(api, sort = "title", order = "asc")
        val result = pagingSource.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false)
        )

        assertTrue(result is PagingSource.LoadResult.Page)
        val page = result as PagingSource.LoadResult.Page
        assertEquals(listOf("3"), page.data.map { it.id })
        assertEquals(2, api.songsRequestCount)
    }

    @Test
    fun issue2_homeScreenPlaybackQueueUsesFullPagedCatalogueInsteadOfSingleSongRoomCache() {
        val song1 = Song(id = "10", title = "Track One", artist = "Artist A")
        val song2 = Song(id = "11", title = "Track Two", artist = "Artist B")
        val song3 = Song(id = "12", title = "Track Three", artist = "Artist C")
        var clickedQueueIds: List<String> = emptyList()

        composeTestRule.setContent {
            val pagedSongs = flowOf(PagingData.from(listOf(song1, song2, song3))).collectAsLazyPagingItems()
            val pagedAlbums = flowOf(PagingData.empty<Album>()).collectAsLazyPagingItems()
            val pagedArtists = flowOf(PagingData.empty<Artist>()).collectAsLazyPagingItems()

            YimlyTheme {
                HomeScreen(
                    userProfile = null,
                    allSongs = listOf(song1), // Simulate single cached/playing song in Room
                    pagedSongs = pagedSongs,
                    recentlyPlayed = emptyList(),
                    recentlyAdded = emptyList(),
                    favoriteSongs = emptyList(),
                    pagedAlbums = pagedAlbums,
                    pagedArtists = pagedArtists,
                    playlists = emptyList(),
                    currentSong = song1,
                    isPlaying = true,
                    onSongClick = { _, queue -> clickedQueueIds = queue.map { it.id } },
                    onAlbumClick = {},
                    onArtistClick = {},
                    onPlaylistClick = {},
                    onFavoritesClick = {},
                    onToggleFavorite = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_screen").performScrollToNode(hasText("Track Two"))
        composeTestRule.onNodeWithText("Track Two").performClick()
        assertEquals(
            "Home playback queue must include all loaded Home Songs, not collapse to the single cached song",
            listOf("10", "11", "12"),
            clickedQueueIds
        )
    }

    @Test
    fun issue2_onAppResumedRefreshesRecentlyAddedWithoutSingleSongRoomFallback() {
        // Seed Room with a single previously played/cached track
        runBlocking {
            database.musicDao().insertSong(
                SongEntity(
                    id = "1",
                    title = "Only Playing Song",
                    artist = "Solo Artist",
                    album = "Single",
                    durationSeconds = 180L
                )
            )
        }

        val api = FakeYimlyApiService(
            allSongs = listOf(
                Song(id = "1", title = "Only Playing Song", artist = "Solo Artist"),
                Song(id = "2", title = "Second Catalogue Song", artist = "Duo Artist")
            )
        )
        val (vm, playbackClient) = createViewModel(api)
        try {
            composeTestRule.setContent {
                val recent by vm.recentlyAddedSongs.collectAsState()
                androidx.compose.material3.Text("RECENT:${recent.joinToString(",") { it.id }}")
            }
            composeTestRule.waitForIdle()

            // Unauthenticated: must emit empty list without hitting /api/songs or falling back to Room's 1 song
            assertEquals(emptyList<Song>(), vm.recentlyAddedSongs.value)
            assertEquals(0, api.songsRequestCount)

            vm.login("GPT", "testtest", rememberMe = true)
            awaitCondition(
                failureMessage = {
                    "Expected 2 recentlyAddedSongs after login; auth=${vm.authState.value}, err=${vm.authError.value}, actual=${vm.recentlyAddedSongs.value}"
                }
            ) {
                vm.recentlyAddedSongs.value.size == 2
            }
            assertEquals(listOf("1", "2"), vm.recentlyAddedSongs.value.map { it.id })

            // Simulate backend catalogue update while app was backgrounded
            api.replaceSongs(
                listOf(
                    Song(id = "99", title = "Fresh Track", artist = "New Artist"),
                    Song(id = "1", title = "Only Playing Song", artist = "Solo Artist"),
                    Song(id = "2", title = "Second Catalogue Song", artist = "Duo Artist")
                )
            )

            vm.onAppResumed()
            awaitCondition(
                failureMessage = {
                    "Expected refreshed recentlyAddedSongs after onAppResumed; actual=${vm.recentlyAddedSongs.value}"
                }
            ) {
                vm.recentlyAddedSongs.value.firstOrNull()?.id == "99"
            }
            assertEquals(listOf("99", "1", "2"), vm.recentlyAddedSongs.value.map { it.id })
        } finally {
            playbackClient.release()
        }
    }

    @Test
    fun issue2_homeScreenShowsAlbumAndArtistRetryWhenRefreshErrors() {
        val errorAlbumsFlow = Pager(PagingConfig(pageSize = 20)) { FailingPagingSource<Album>() }.flow
        val errorArtistsFlow = Pager(PagingConfig(pageSize = 20)) { FailingPagingSource<Artist>() }.flow

        composeTestRule.setContent {
            val pagedSongs = flowOf(PagingData.empty<Song>()).collectAsLazyPagingItems()
            val pagedAlbums = errorAlbumsFlow.collectAsLazyPagingItems()
            val pagedArtists = errorArtistsFlow.collectAsLazyPagingItems()

            YimlyTheme {
                HomeScreen(
                    userProfile = null,
                    allSongs = emptyList(),
                    pagedSongs = pagedSongs,
                    recentlyPlayed = emptyList(),
                    recentlyAdded = emptyList(),
                    favoriteSongs = emptyList(),
                    pagedAlbums = pagedAlbums,
                    pagedArtists = pagedArtists,
                    playlists = emptyList(),
                    currentSong = null,
                    isPlaying = false,
                    onSongClick = { _, _ -> },
                    onAlbumClick = {},
                    onArtistClick = {},
                    onPlaylistClick = {},
                    onFavoritesClick = {},
                    onToggleFavorite = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_albums_retry_btn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_artists_retry_btn").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun issue3And4_musicLibraryScreenRendersPlayAllAndShuffleAllButtons() {
        val songs = listOf(
            Song(id = "1", title = "Alpha", artist = "Artist 1"),
            Song(id = "2", title = "Beta", artist = "Artist 2")
        )
        var playAllClicks = 0
        var shuffleAllClicks = 0

        composeTestRule.setContent {
            val pagedSongs = flowOf(PagingData.from(songs)).collectAsLazyPagingItems()
            val pagedAlbums = flowOf(PagingData.empty<Album>()).collectAsLazyPagingItems()
            val pagedArtists = flowOf(PagingData.empty<Artist>()).collectAsLazyPagingItems()

            YimlyTheme {
                MusicLibraryScreen(
                    pagedSongs = pagedSongs,
                    catalogueSort = "title",
                    catalogueOrder = "asc",
                    onCatalogueSortChange = { _, _ -> },
                    pagedAlbums = pagedAlbums,
                    pagedArtists = pagedArtists,
                    playlists = emptyList(),
                    favoriteSongs = emptyList(),
                    currentSong = null,
                    isPlaying = false,
                    onSongClick = { _, _ -> },
                    onAlbumClick = {},
                    onArtistClick = {},
                    onPlaylistClick = {},
                    onToggleFavorite = {},
                    onCreatePlaylist = { _, _, _ -> },
                    onPlayAllClick = { playAllClicks++ },
                    onShuffleAllClick = { shuffleAllClicks++ }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("music_play_all_btn").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("music_shuffle_all_btn").assertIsDisplayed().performClick()

        assertEquals(1, playAllClicks)
        assertEquals(1, shuffleAllClicks)
    }

    @Test
    fun issue3And4_playAllAndShuffleAllQueueCompleteMultiPageCatalogueAndAvoidInstrumentalLookups() {
        val catalogue = (1..54).map { idx ->
            Song(id = idx.toString(), title = "Song ${idx.toString().padStart(2, '0')}", artist = "Artist $idx")
        } + Song(id = "inst-55", title = "Song 01 (Instrumental)", artist = "Artist 1", variant = "instrumental")

        val api = FakeYimlyApiService(allSongs = catalogue, forcedPageSize = 20)
        val (vm, playbackClient) = createViewModel(api)
        try {
            var dispatchedFirstSong: Song? = null
            var dispatchedPlaylist: List<Song> = emptyList()
            var dispatchedStartIndex = -1

            playbackClient.onDispatchPlaySong = { first, list, idx ->
                dispatchedFirstSong = first
                dispatchedPlaylist = list
                dispatchedStartIndex = idx
            }

            vm.login("GPT", "testtest", rememberMe = true)
            awaitCondition(
                failureMessage = {
                    "Expected Authenticated state; actual=${vm.authState.value}, err=${vm.authError.value}"
                }
            ) {
                vm.authState.value is AuthState.Authenticated
            }

            vm.playAllSongs()
            awaitCondition(
                failureMessage = { "Expected 54 dispatched tracks for Play All; actual=${dispatchedPlaylist.size}" }
            ) {
                dispatchedPlaylist.size == 54
            }
            assertEquals((1..54).map { it.toString() }, dispatchedPlaylist.map { it.id })
            assertEquals("1", dispatchedFirstSong?.id)
            assertEquals(0, dispatchedStartIndex)

            // Reset & verify Shuffle All loads the complete 54-track catalogue and starts at index 0
            dispatchedFirstSong = null
            dispatchedPlaylist = emptyList()
            dispatchedStartIndex = -1

            vm.shuffleAllSongs()
            awaitCondition(
                failureMessage = { "Expected 54 dispatched tracks for Shuffle All; actual=${dispatchedPlaylist.size}" }
            ) {
                dispatchedPlaylist.size == 54
            }
            assertEquals((1..54).map { it.toString() }.toSet(), dispatchedPlaylist.map { it.id }.toSet())
            assertEquals(dispatchedPlaylist.first().id, dispatchedFirstSong?.id)
            assertEquals(0, dispatchedStartIndex)

            // Verify resolvePlayableTrack(wantInstrumental = false) does not issue per-song /api/songs?query= calls
            val searchCallsBefore = api.songsQuerySearchCount
            val repo = MusicRepository(
                musicDao = database.musicDao(),
                apiService = api,
                coroutineScope = repoScope,
                context = context,
                preferencesManager = preferencesManager
            )
            runBlocking {
                repo.resolvePlayableTrack(catalogue.first(), wantInstrumental = false)
            }
            assertEquals(searchCallsBefore, api.songsQuerySearchCount)

            // Verify PlaybackQueueHandoff preserves large queues cleanly for Binder IPC safety
            val largeQueue = (1..1288).map { Song(id = it.toString(), title = "Track $it") }
            val key = PlaybackQueueHandoff.put(largeQueue.first(), largeQueue)
            val retrieved = PlaybackQueueHandoff.take(key)
            assertNotNull(retrieved)
            assertEquals(1288, retrieved?.second?.size)
        } finally {
            playbackClient.release()
        }
    }

    @Test
    fun issue5_musicLibraryAlbumsAndArtistsTabsShowLoadedItemsAndErrorRetry() {
        val sampleAlbums = listOf(Album(id = "a1", title = "Midnight Echoes", artist = "Robin", songCount = 8))
        val sampleArtists = listOf(Artist(id = "ar1", name = "Robin", songCount = 8))

        composeTestRule.setContent {
            val pagedSongs = flowOf(PagingData.empty<Song>()).collectAsLazyPagingItems()
            val pagedAlbums = flowOf(PagingData.from(sampleAlbums)).collectAsLazyPagingItems()
            val pagedArtists = flowOf(PagingData.from(sampleArtists)).collectAsLazyPagingItems()

            YimlyTheme {
                MusicLibraryScreen(
                    pagedSongs = pagedSongs,
                    catalogueSort = "title",
                    catalogueOrder = "asc",
                    onCatalogueSortChange = { _, _ -> },
                    pagedAlbums = pagedAlbums,
                    pagedArtists = pagedArtists,
                    playlists = emptyList(),
                    favoriteSongs = emptyList(),
                    currentSong = null,
                    isPlaying = false,
                    onSongClick = { _, _ -> },
                    onAlbumClick = {},
                    onArtistClick = {},
                    onPlaylistClick = {},
                    onToggleFavorite = {},
                    onCreatePlaylist = { _, _, _ -> }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Albums").performClick()
        composeTestRule.onNodeWithTag("library_album_a1").assertIsDisplayed()
        composeTestRule.onNodeWithText("Midnight Echoes").assertIsDisplayed()

        composeTestRule.onNodeWithText("Artists").performClick()
        composeTestRule.onNodeWithTag("library_artist_ar1").assertIsDisplayed()
        composeTestRule.onNodeWithText("Robin").assertIsDisplayed()
    }

    @Test
    fun issue5_musicLibraryAlbumsAndArtistsTabsShowRetryOnPagingError() {
        val errorAlbumsFlow = Pager(PagingConfig(pageSize = 20)) { FailingPagingSource<Album>() }.flow
        val errorArtistsFlow = Pager(PagingConfig(pageSize = 20)) { FailingPagingSource<Artist>() }.flow

        composeTestRule.setContent {
            val pagedSongs = flowOf(PagingData.empty<Song>()).collectAsLazyPagingItems()
            val pagedAlbums = errorAlbumsFlow.collectAsLazyPagingItems()
            val pagedArtists = errorArtistsFlow.collectAsLazyPagingItems()

            YimlyTheme {
                MusicLibraryScreen(
                    pagedSongs = pagedSongs,
                    catalogueSort = "title",
                    catalogueOrder = "asc",
                    onCatalogueSortChange = { _, _ -> },
                    pagedAlbums = pagedAlbums,
                    pagedArtists = pagedArtists,
                    playlists = emptyList(),
                    favoriteSongs = emptyList(),
                    currentSong = null,
                    isPlaying = false,
                    onSongClick = { _, _ -> },
                    onAlbumClick = {},
                    onArtistClick = {},
                    onPlaylistClick = {},
                    onToggleFavorite = {},
                    onCreatePlaylist = { _, _, _ -> }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Albums").performClick()
        composeTestRule.onNodeWithTag("library_albums_retry_btn").assertIsDisplayed()

        composeTestRule.onNodeWithText("Artists").performClick()
        composeTestRule.onNodeWithTag("library_artists_retry_btn").assertIsDisplayed()
    }

    private class FailingPagingSource<T : Any> : PagingSource<String, T>() {
        override fun getRefreshKey(state: PagingState<String, T>): String? = null
        override suspend fun load(params: LoadParams<String>): LoadResult<String, T> {
            return LoadResult.Error(IllegalStateException("Simulated network error"))
        }
    }

    private class FakeYimlyApiService(
        allSongs: List<Song> = emptyList(),
        private val allAlbums: List<Album> = listOf(Album(id = "100", title = "Demo Album", artist = "Demo Artist", songCount = 3)),
        private val allArtists: List<Artist> = listOf(Artist(id = "200", name = "Demo Artist", songCount = 3)),
        private val forcedPageSize: Int? = null
    ) : YimlyApiService {
        private var songsList: List<Song> = allSongs
        @Volatile var songsRequestCount = 0
        @Volatile var songsQuerySearchCount = 0
        @Volatile var albumsRequestCount = 0
        @Volatile var artistsRequestCount = 0

        fun replaceSongs(updated: List<Song>) {
            songsList = updated
        }

        override suspend fun login(request: LoginRequest): LoginResponse {
            return LoginResponse(
                token = "fake_jwt_token_for_tests",
                user = UserProfile(id = "7", username = request.username, role = "user")
            )
        }

        override suspend fun getProfile(): AuthMeResponse {
            return AuthMeResponse(user = UserProfile(id = "7", username = "GPT", role = "user"))
        }

        override suspend fun logout(): Map<String, Any> = mapOf("ok" to true)

        override suspend fun searchInstant(query: String, limit: Int): InstantSearchResponse = InstantSearchResponse()

        override suspend fun getSongs(
            query: String?,
            sort: String,
            order: String,
            limit: Int,
            cursor: String?,
            startsWith: String?,
            favoritesOnly: Boolean?,
            offset: Int?
        ): SongPageResponse {
            songsRequestCount++
            if (!query.isNullOrBlank()) {
                songsQuerySearchCount++
            }
            val effectiveLimit = forcedPageSize?.let { minOf(it, limit) } ?: limit
            val startIndex = cursor?.toIntOrNull() ?: 0
            val slice = songsList.drop(startIndex).take(effectiveLimit)
            val nextIdx = startIndex + slice.size
            val nextCursor = if (nextIdx < songsList.size) nextIdx.toString() else null
            return SongPageResponse(items = slice, total = songsList.size, nextCursor = nextCursor)
        }

        override suspend fun getSongById(id: String): SongResponse {
            val song = songsList.firstOrNull { it.id == id } ?: Song(id = id, title = "Song $id")
            return SongResponse(song)
        }

        override suspend fun issueStreamTicket(id: Long): StreamTicketResponse =
            StreamTicketResponse(ticket = "t", expiresAt = "2030-01-01", songId = id)

        override suspend fun getAlbums(limit: Int?, cursor: String?): AlbumListResponse {
            albumsRequestCount++
            return AlbumListResponse(items = allAlbums, total = allAlbums.size, nextCursor = null)
        }

        override suspend fun getAlbumSongs(albumId: Long, limit: Int, cursor: String?): SongPageResponse =
            SongPageResponse(items = emptyList(), total = 0, nextCursor = null)

        override suspend fun getArtists(limit: Int?, cursor: String?): ArtistListResponse {
            artistsRequestCount++
            return ArtistListResponse(items = allArtists, total = allArtists.size, nextCursor = null)
        }

        override suspend fun getArtistSongs(artistId: Long, limit: Int, cursor: String?): SongPageResponse =
            SongPageResponse(items = emptyList(), total = 0, nextCursor = null)

        override suspend fun getPlaylists(): PlaylistListResponse = PlaylistListResponse(emptyList())
        override suspend fun getPlaylistById(id: String): PlaylistDetailResponse =
            PlaylistDetailResponse(playlist = Playlist(id = id, name = "Playlist"))
        override suspend fun createPlaylist(request: CreatePlaylistRequest): PlaylistResponse =
            PlaylistResponse(Playlist(id = "p1", name = request.name))
        override suspend fun updatePlaylist(id: String, request: UpdatePlaylistRequest): PlaylistResponse =
            PlaylistResponse(Playlist(id = id, name = request.name))
        override suspend fun uploadPlaylistCover(id: String, coverBody: RequestBody): Playlist =
            Playlist(id = id, name = "Playlist")
        override suspend fun deletePlaylistCover(id: String): PlaylistResponse =
            PlaylistResponse(Playlist(id = id, name = "Playlist"))
        override suspend fun deletePlaylist(id: String): Map<String, Any> = emptyMap()
        override suspend fun addSongToPlaylist(id: String, request: AddPlaylistSongRequest): Map<String, Any> = emptyMap()
        override suspend fun removeSongFromPlaylist(playlistId: String, songId: String): Map<String, Any> = emptyMap()
        override suspend fun sharePlaylist(id: String, request: SharePlaylistRequest): Map<String, Any> = emptyMap()
        override suspend fun lookupUser(username: String): UserLookupResponse =
            throw UnsupportedOperationException()
        override suspend fun getFavorites(): FavoritesResponse = FavoritesResponse(emptyList())
        override suspend fun addFavorite(songId: String): Map<String, Any> = emptyMap()
        override suspend fun removeFavorite(songId: String): Map<String, Any> = emptyMap()
        override suspend fun getLyrics(songId: String): LyricsResponse = LyricsResponse(songId = songId.toLongOrNull() ?: 0L)
        override suspend fun saveLyrics(id: String, request: SaveLyricsRequest): Map<String, Any> = emptyMap()
        override suspend fun deleteLrc(id: String): Map<String, Any> = emptyMap()
        override suspend fun deleteSong(id: String): Map<String, Any> = emptyMap()
        override suspend fun updateLyricsOffset(id: String, request: UpdateLyricsOffsetRequest): Map<String, Any> = emptyMap()
        override suspend fun resolveDownloader(request: DownloaderResolveRequest): DownloaderResolveResponse = DownloaderResolveResponse()
        override suspend fun startDownload(request: DownloaderStartRequest): DownloaderStartResponse =
            throw UnsupportedOperationException()
        override suspend fun getDownloadJobs(): DownloaderJobsResponse = DownloaderJobsResponse()
        override suspend fun cancelDownloadJob(jobId: String): Map<String, Any> = emptyMap()
    }
}
