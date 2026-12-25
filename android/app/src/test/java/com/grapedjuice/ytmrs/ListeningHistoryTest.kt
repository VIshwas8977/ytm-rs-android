package com.grapedjuice.ytmrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.ZonedDateTime

class ListeningHistoryTest {
    private fun event(
        id: String,
        title: String = "Song $id",
        artist: String = "Artist A",
        durationSecs: Long = 180L,
        year: Int = 2026,
        month: Int = 12,
        day: Int = 25,
        minuteOffset: Int = 0,
    ): HistoryPlayEvent {
        val ms = ZonedDateTime.of(year, month, day, 12, 0, 0, 0, ZoneOffset.UTC)
            .plusMinutes(minuteOffset.toLong())
            .toInstant()
            .toEpochMilli()
        return HistoryPlayEvent(
            trackId = id,
            title = title,
            artists = artist,
            artistId = null,
            album = null,
            albumId = null,
            durationSecs = durationSecs,
            thumbnailUrl = null,
            playedAtMs = ms,
        )
    }

    @Test
    fun recentlyPlayedDeduplicatesAndOrdersNewestFirst() {
        val events = listOf(
            event("a", minuteOffset = 1),
            event("b", minuteOffset = 2),
            event("a", minuteOffset = 3),
        )
        val recent = HistoryAggregator.recentlyPlayed(events)
        assertEquals(listOf("a", "b"), recent.map { it.trackId })
    }

    @Test
    fun topSongsAndTopArtistsRankByPlayCount() {
        val events = listOf(
            event("s1", artist = "Tame Impala", minuteOffset = 1),
            event("s2", artist = "Daft Punk", minuteOffset = 2),
            event("s1", artist = "Tame Impala", minuteOffset = 3),
            event("s3", artist = "Tame Impala", minuteOffset = 4),
        )
        val topSongs = HistoryAggregator.topSongs(events)
        assertEquals("s1", topSongs.first().track.id)
        assertEquals(2, topSongs.first().playCount)

        val topArtists = HistoryAggregator.topArtists(events)
        assertEquals("Tame Impala", topArtists.first().artistName)
        assertEquals(3, topArtists.first().playCount)
        assertEquals(2, topArtists.first().uniqueSongs)
    }

    @Test
    fun monthlyRecapFiltersByMonthAndComputesTotals() {
        val events = listOf(
            event("dec1", artist = "Artist 1", durationSecs = 240L, year = 2026, month = 12, minuteOffset = 1),
            event("dec1", artist = "Artist 1", durationSecs = 240L, year = 2026, month = 12, minuteOffset = 2),
            event("nov1", artist = "Artist 2", durationSecs = 300L, year = 2026, month = 11, minuteOffset = 1),
        )
        val dec = HistoryAggregator.monthlyRecap(events, YearMonth.of(2026, 12), ZoneOffset.UTC)
        assertEquals(2, dec.totalPlays)
        assertEquals(8L, dec.totalMinutes)
        assertEquals(1, dec.uniqueTracks)
        assertEquals("dec1", dec.topSong?.track?.id)

        val emptyJan = HistoryAggregator.monthlyRecap(events, YearMonth.of(2026, 1), ZoneOffset.UTC)
        assertEquals(0, emptyJan.totalPlays)
        assertNull(emptyJan.topSong)
    }
}
