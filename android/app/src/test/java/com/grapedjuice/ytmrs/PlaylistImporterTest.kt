package com.grapedjuice.ytmrs

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistImporterTest {
    @Test
    fun parsesCsvWithHeaderColumns() {
        val csv = """
            Track Name,Artist Name(s),Album Name
            "Blinding Lights","The Weeknd","After Hours"
            "Take On Me","a-ha","Hunting High and Low"
        """.trimIndent()
        val preview = PlaylistImporterEngine.parseFromTextOrCsv(csv, "My Mix")
        assertEquals("CSV Import", preview.sourceName)
        assertEquals(2, preview.tracks.size)
        assertEquals("Blinding Lights", preview.tracks[0].title)
        assertEquals("The Weeknd", preview.tracks[0].artist)
        assertEquals("Take On Me", preview.tracks[1].title)
    }

    @Test
    fun parsesPlainTextSongDashArtistLines() {
        val raw = """
            1. Starboy - The Weeknd
            2) Instant Crush - Daft Punk
        """.trimIndent()
        val preview = PlaylistImporterEngine.parseFromTextOrCsv(raw, "Custom")
        assertEquals("Text List", preview.sourceName)
        assertEquals(2, preview.tracks.size)
        assertEquals("Starboy", preview.tracks[0].title)
        assertEquals("The Weeknd", preview.tracks[0].artist)
    }
}
