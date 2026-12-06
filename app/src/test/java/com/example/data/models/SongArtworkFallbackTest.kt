package com.example.data.models

import com.example.data.db.toEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class SongArtworkFallbackTest {
    @Test
    fun songArtworkCandidatesKeepSongAlbumAndArtistSourcesInOrder() {
        val song = Song(
            id = "42",
            title = "Example",
            explicitArtworkUrl = "/api/songs/42/artwork",
            albumArtworkUrl = "/api/albums/7/artwork",
            artistArtworkUrl = "/api/artists/3/artwork"
        )
        assertEquals(
            listOf("/api/songs/42/artwork", "/api/albums/7/artwork", "/api/artists/3/artwork"),
            song.rawArtworkCandidates
        )
    }

    @Test
    fun roomEntityPreservesAlbumAndArtistFallbacksAcrossCacheReload() {
        val song = Song(
            id = "42",
            title = "Example",
            albumArtworkUrl = "/api/albums/7/artwork",
            artistArtworkUrl = "/api/artists/3/artwork"
        )
        val restored = song.toEntity().toSong()
        assertEquals(
            listOf("/api/albums/7/artwork", "/api/artists/3/artwork"),
            restored.rawArtworkCandidates
        )
    }
}
