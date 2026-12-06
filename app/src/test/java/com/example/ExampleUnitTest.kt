package com.example

import org.junit.Assert.*
import com.example.data.models.Song
import com.example.data.models.Playlist
import com.example.data.models.Album
import com.example.data.models.Artist
import com.example.data.datastore.ServerUrlConfig
import com.example.ui.components.resolveCoverUrl
import com.example.data.db.toEntity
import org.junit.Test

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun instrumentalCatalogueEntryUsesInstrumentalVariantEvenWithStaleCachedUrl() {
    val song = Song(
      id = "42",
      title = "Test Song",
      variant = "instrumental",
      explicitAudioUrl = "https://yimly.example/api/songs/42/audio?variant=original"
    )

    assertTrue(song.isInstrumentalTrack)
    assertTrue(song.audioUrl.endsWith("/api/songs/42/audio?variant=instrumental"))
  }

  @Test
  fun songArtworkResolvesYimzoRelativeRouteAgainstActiveServer() {
    val previous = ServerUrlConfig.activeServerUrl
    try {
      ServerUrlConfig.activeServerUrl = "https://yimly.robinhort.link/"
      val song = Song(id = "42", title = "Test Song", explicitArtworkUrl = "/api/songs/42/artwork")
      assertEquals("https://yimly.robinhort.link/api/songs/42/artwork", song.artworkUrl)
    } finally {
      ServerUrlConfig.activeServerUrl = previous
    }
  }

  @Test
  fun songArtworkPreservesAbsoluteUrlAndFallsBackToAlbumArtwork() {
    val previous = ServerUrlConfig.activeServerUrl
    try {
      ServerUrlConfig.activeServerUrl = "https://yimly.robinhort.link"
      val external = Song(id = "42", title = "External", explicitArtworkUrl = "https://cdn.example/cover.jpg")
      assertEquals("https://cdn.example/cover.jpg", external.artworkUrl)

      val albumFallback = Song(
        id = "43",
        title = "Album fallback",
        albumArtworkUrl = "/api/albums/9/artwork"
      )
      assertEquals("https://yimly.robinhort.link/api/albums/9/artwork", albumFallback.artworkUrl)
    } finally {
      ServerUrlConfig.activeServerUrl = previous
    }
  }

  @Test
  fun playlistCoverRelativePathResolvesAgainstTheCurrentServer() {
    val coverPath = "/api/playlists/7/cover"
    assertEquals("https://old.example/api/playlists/7/cover", coverPath.resolveCoverUrl("https://old.example"))
    assertEquals("https://new.example/api/playlists/7/cover", coverPath.resolveCoverUrl("https://new.example"))
  }

  @Test
  fun songArtworkPrefersAlbumArtworkBeforeArtistArtwork() {
    val previous = ServerUrlConfig.activeServerUrl
    try {
      ServerUrlConfig.activeServerUrl = "https://yimly.robinhort.link"
      val song = Song(
        id = "44",
        title = "Fallback order",
        artistArtworkUrl = "/api/artists/8/artwork",
        albumArtworkUrl = "/api/albums/9/artwork"
      )
      assertEquals("https://yimly.robinhort.link/api/albums/9/artwork", song.artworkUrl)
    } finally {
      ServerUrlConfig.activeServerUrl = previous
    }
  }

  @Test
  fun albumAndArtistArtworkResolveRelativeYimzoRoutes() {
    val previous = ServerUrlConfig.activeServerUrl
    try {
      ServerUrlConfig.activeServerUrl = "https://yimly.robinhort.link"
      val album = Album(
        id = "9",
        title = "Album",
        explicitArtworkUrl = "/api/albums/9/artwork",
        artworkPath = "cover-hash.jpg"
      )
      assertEquals("https://yimly.robinhort.link/api/albums/9/artwork", album.artworkUrl)

      val artist = Artist(
        id = "8",
        name = "Artist",
        explicitArtworkUrl = "/api/artists/8/artwork",
        artworkPath = "Artist/artist.jpg"
      )
      assertEquals("https://yimly.robinhort.link/api/artists/8/artwork", artist.avatarUrl)
    } finally {
      ServerUrlConfig.activeServerUrl = previous
    }
  }

  @Test
  fun cachedArtworkRouteUsesTheCurrentServerAfterServerUrlChanges() {
    val previous = ServerUrlConfig.activeServerUrl
    try {
      ServerUrlConfig.activeServerUrl = "https://old.example"
      val songEntity = Song(
        id = "42",
        title = "Cached song",
        explicitArtworkUrl = "/api/songs/42/artwork"
      ).toEntity()
      val albumEntity = Album(
        id = "9",
        title = "Cached album",
        artworkPath = "cover-hash.jpg"
      ).toEntity()
      val artistEntity = Artist(
        id = "8",
        name = "Cached artist",
        artworkPath = "Artist/artist.jpg"
      ).toEntity()

      ServerUrlConfig.activeServerUrl = "https://new.example"
      assertEquals("https://new.example/api/songs/42/artwork", songEntity.toSong().artworkUrl)
      assertEquals("https://new.example/api/albums/9/artwork", albumEntity.toAlbum().artworkUrl)
      assertEquals("https://new.example/api/artists/8/artwork", artistEntity.toArtist().avatarUrl)
    } finally {
      ServerUrlConfig.activeServerUrl = previous
    }
  }

  @Test
  fun instrumentalCatalogueEntryUsesInstrumentalAsItsPrimaryAudioVariant() {
    val song = Song(
      id = "51",
      title = "Instrumental-only song",
      variant = "instrumental",
      isInstrumental = true,
      hasOriginal = false,
      hasInstrumental = true
    )

    assertEquals("instrumental", song.primaryAudioVariant)
    assertTrue(song.audioUrl.endsWith("/api/songs/51/audio?variant=instrumental"))
  }

  @Test
  fun originalCatalogueEntryKeepsOriginalAsItsPrimaryAudioVariant() {
    val song = Song(
      id = "52",
      title = "Original song",
      variant = "original",
      isInstrumental = false,
      hasOriginal = true,
      hasInstrumental = true
    )

    assertEquals("original", song.primaryAudioVariant)
  }

  @Test
  fun failedDownloadIsRetriedOnlyOnceAndNeverAfterCancellation() {
    assertTrue(com.example.ui.shouldRetryFailedDownload("failed", "failed", hasAttemptedRetry = false))
    assertTrue(com.example.ui.shouldRetryFailedDownload(null, "failed", hasAttemptedRetry = false))
    assertFalse(com.example.ui.shouldRetryFailedDownload("failed", "failed", hasAttemptedRetry = true))
    assertFalse(com.example.ui.shouldRetryFailedDownload("cancelled", "cancelled", hasAttemptedRetry = false))
  }

  @Test
  fun songWithoutAnyArtworkDoesNotInventAnArtworkRequest() {
    val song = Song(id = "42", title = "No artwork")
    assertNull(song.artworkUrl)
  }

  @Test
  fun playlistCoverAcceptsYimzoRelativeArtworkRoute() {
    val playlist = Playlist(
      id = "7",
      name = "Community mix",
      rawCoverUrl = "/api/playlists/7/cover"
    )

    assertEquals("/api/playlists/7/cover", playlist.coverUrl)
  }
}
