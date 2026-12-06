package com.example

import org.junit.Assert.*
import com.example.data.models.Song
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
}
