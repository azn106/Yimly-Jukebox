package com.example.data.repository

import com.example.data.models.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstrumentalTrackMatchingTest {
    @Test
    fun discoversSeparateInstrumentalByTitleArtistAndAlbum() {
        val original = Song(
            id = "10",
            title = "Example Song",
            artist = "Example Artist",
            album = "Example Album"
        )
        val instrumental = Song(
            id = "11",
            title = "Example Song (Instrumental)",
            artist = "Example Artist",
            album = "Example Album",
            variant = "instrumental"
        )

        assertEquals(
            instrumental.id,
            MusicRepository.findMatchingInstrumental(original, listOf(instrumental))?.id
        )
    }

    @Test
    fun doesNotMatchInstrumentalForDifferentArtist() {
        val original = Song(
            id = "10",
            title = "Example Song",
            artist = "Example Artist",
            album = "Example Album"
        )
        val unrelatedInstrumental = Song(
            id = "11",
            title = "Example Song (Instrumental)",
            artist = "Different Artist",
            album = "Example Album",
            variant = "instrumental"
        )

        assertNull(MusicRepository.findMatchingInstrumental(original, listOf(unrelatedInstrumental)))
    }
}
