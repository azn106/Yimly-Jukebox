package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import com.example.data.datastore.ServerUrlConfig
import com.example.data.models.AlbumListResponse
import com.example.data.models.ArtistListResponse
import com.example.data.models.ExternalTrack
import com.example.data.models.LyricsDisplayConfig
import com.example.data.models.SearchResult
import com.example.data.models.Song
import com.example.data.repository.MusicRepository
import com.example.playback.PlaybackInfo
import com.example.ui.player.FullPlayerScreen
import com.example.ui.search.SearchScreen
import com.example.ui.theme.YimlyTheme
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QaRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun albumAndArtistMoshiDeserializationParsesCamelCaseSongCount() {
        val previous = ServerUrlConfig.activeServerUrl
        try {
            ServerUrlConfig.activeServerUrl = "https://yimzo.robinhort.link"
            val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

            val albumJson = """
                {
                  "items": [
                    {
                      "id": 3528,
                      "title": "Demo Album",
                      "artistName": "Demo Artist",
                      "artworkUrl": "/api/albums/3528/artwork",
                      "songCount": 7
                    }
                  ],
                  "total": 1017,
                  "nextCursor": null
                }
            """.trimIndent()
            val albumResponse = moshi.adapter(AlbumListResponse::class.java).fromJson(albumJson)!!
            assertEquals(1, albumResponse.items.size)
            assertEquals(7, albumResponse.items.first().songCount)
            assertEquals(
                "https://yimzo.robinhort.link/api/albums/3528/artwork",
                albumResponse.items.first().artworkUrl
            )

            val artistJson = """
                {
                  "items": [
                    {
                      "id": 469,
                      "name": "Demo Artist",
                      "artworkPath": null,
                      "songCount": 12
                    }
                  ],
                  "total": 715,
                  "nextCursor": null
                }
            """.trimIndent()
            val artistResponse = moshi.adapter(ArtistListResponse::class.java).fromJson(artistJson)!!
            assertEquals(1, artistResponse.items.size)
            assertEquals(12, artistResponse.items.first().songCount)
        } finally {
            ServerUrlConfig.activeServerUrl = previous
        }
    }

    @Test
    fun searchScreenRendersDownloadProgressForExternalTrackIdentityKey() {
        val track = ExternalTrack(
            title = "Never Gonna Give You Up",
            artist = "Rick Astley",
            album = "Whenever You Need Somebody",
            durationSeconds = 213L
        )
        val expectedKey = MusicRepository.externalTrackIdentity(track)
        assertEquals("never gonna give you up|rick astley|whenever you need somebody|213", expectedKey)

        composeTestRule.setContent {
            val pagedSearchSongs = flowOf(PagingData.empty<Song>()).collectAsLazyPagingItems()
            YimlyTheme {
                SearchScreen(
                    searchQuery = "never gonna",
                    onQueryChange = {},
                    searchResult = SearchResult(externalSongs = listOf(track)),
                    pagedSearchSongs = pagedSearchSongs,
                    currentSong = null,
                    isPlaying = false,
                    onSongClick = { _, _ -> },
                    onAlbumClick = {},
                    onArtistClick = {},
                    onPlaylistClick = {},
                    onToggleFavorite = {},
                    downloadStatusMap = mapOf(expectedKey to "Downloading"),
                    downloadProgressMap = mapOf(expectedKey to 42)
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Downloading").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Cancel download").assertIsDisplayed()
    }

    @Test
    fun fullPlayerReflectsLiveFavoriteIdsEvenWhenSongDtoIsNotFavorited() {
        val remoteSong = Song(
            id = "1275",
            title = "(Only) About Love (Demo)",
            artist = "Demo Artist",
            isFavorite = false
        )
        var favoriteIds by mutableStateOf(setOf("1275"))

        composeTestRule.setContent {
            YimlyTheme {
                FullPlayerScreen(
                    playbackInfo = PlaybackInfo(currentSong = remoteSong, isPlaying = false),
                    lyricsData = null,
                    songOffsetMs = 0L,
                    lyricsConfig = LyricsDisplayConfig(),
                    favoriteSongIds = favoriteIds,
                    onCollapse = {},
                    onTogglePlayPause = {},
                    onNext = {},
                    onPrevious = {},
                    onSeekTo = {},
                    onToggleShuffle = {},
                    onCycleRepeatMode = {},
                    onToggleFavorite = {},
                    onSaveLyricsConfig = {},
                    onLyricsOffsetChange = {},
                    onRemoveFromQueue = {},
                    onReorderQueue = { _, _ -> },
                    onClearQueue = {},
                    onPlayQueueItem = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Remove from favorites").assertIsDisplayed()

        favoriteIds = emptySet()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Add to favorites").assertIsDisplayed()
    }
}
