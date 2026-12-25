package com.grapedjuice.ytmrs

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.ytm_android_bindings.TrackItem

class ListenBrainzTest {
    private val sampleTrack = TrackItem(
        id = "vid123",
        title = "Take On Me",
        artists = "a-ha",
        artistId = null,
        album = "Hunting High and Low",
        albumId = null,
        durationSecs = 225u,
        plays = null,
        thumbnailUrl = null,
        isExplicit = false,
        isVideo = false,
    )

    @Test
    fun buildsPlayingNowPayloadWithoutTimestamp() {
        val raw = ListenBrainzClient.buildSubmitListensPayload("playing_now", sampleTrack)
        val json = JSONObject(raw)
        assertEquals("playing_now", json.getString("listen_type"))
        val entry = json.getJSONArray("payload").getJSONObject(0)
        assertFalse(entry.has("listened_at"))
        val meta = entry.getJSONObject("track_metadata")
        assertEquals("a-ha", meta.getString("artist_name"))
        assertEquals("Take On Me", meta.getString("track_name"))
        assertEquals("Hunting High and Low", meta.getString("release_name"))
        assertEquals(225, meta.getJSONObject("additional_info").getInt("duration"))
    }

    @Test
    fun buildsSingleScrobblePayloadWithTimestamp() {
        val raw = ListenBrainzClient.buildSubmitListensPayload("single", sampleTrack, 1_700_000_000L)
        val json = JSONObject(raw)
        assertEquals("single", json.getString("listen_type"))
        val entry = json.getJSONArray("payload").getJSONObject(0)
        assertTrue(entry.has("listened_at"))
        assertEquals(1_700_000_000L, entry.getLong("listened_at"))
    }
}
