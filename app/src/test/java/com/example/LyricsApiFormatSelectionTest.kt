package com.example

import com.example.data.models.LyricsFormatMode
import com.example.data.repository.selectLyricsContent
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsApiFormatSelectionTest {
    private val lrc = "[00:01.00]First line\n[00:03.00]Second line\n[00:05.00]Third line"
    private val elrc = "[00:01.00]<00:01.20>First <00:01.60>line\n[00:03.00]<00:03.20>Second <00:03.60>line\n[00:05.00]<00:05.20>Third <00:05.60>line"

    @Test
    fun selectsEachServerFormatIndependently() {
        assertEquals(elrc, selectLyricsContent(lrc, elrc, LyricsFormatMode.ELRC))
        assertEquals(lrc, selectLyricsContent(lrc, elrc, LyricsFormatMode.LRC))
    }

    @Test
    fun fallsBackToLrcWhenElrcIsUnavailable() {
        assertEquals(lrc, selectLyricsContent(lrc, null, LyricsFormatMode.ELRC))
    }

    @Test
    fun convertsElrcToCleanLrcWhenLrcIsUnavailableOrMislabelled() {
        val converted = selectLyricsContent(null, elrc, LyricsFormatMode.LRC)
        assertEquals("[00:01.00] First line\n[00:03.00] Second line\n[00:05.00] Third line", converted)
        assertEquals(converted, selectLyricsContent(elrc, null, LyricsFormatMode.LRC))
    }
}
