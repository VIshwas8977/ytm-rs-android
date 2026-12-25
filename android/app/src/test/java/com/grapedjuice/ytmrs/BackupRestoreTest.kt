package com.grapedjuice.ytmrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import uniffi.ytm_android_bindings.AudioPreferenceValue

class BackupRestoreTest {
    @Test
    fun roundTripPreservesSettingsCdDeckAndHistoryWithoutSecrets() {
        val settings = AppSettings(
            privateMode = true,
            audioPreference = AudioPreferenceValue.OPUS,
            amoledBlack = true,
        )
        val deck = listOf(
            HomeCdPlaylist(
                id = "PL123",
                title = "Synthwave",
                subtitle = "12 tracks",
                thumbnailUrl = "https://example.com/art.jpg",
                isAlbum = false,
            )
        )
        val history = listOf(
            HistoryPlayEvent(
                trackId = "vid1",
                title = "Take On Me",
                artists = "a-ha",
                artistId = null,
                album = "Hunting High and Low",
                albumId = null,
                durationSecs = 225L,
                thumbnailUrl = null,
                playedAtMs = 1_700_000_000_000L,
            )
        )

        val json = BackupRestoreManager.serializeToJson(settings, deck, history, exportedAtMs = 12345L)
        val lower = json.lowercase()
        assertFalse(lower.contains("cookie"))
        assertFalse(lower.contains("sapisid"))
        assertFalse(lower.contains("token"))

        val restored = BackupRestoreManager.deserializeFromJson(json)
        assertEquals(true, restored.settings.privateMode)
        assertEquals(AudioPreferenceValue.OPUS, restored.settings.audioPreference)
        assertEquals(true, restored.settings.amoledBlack)
        assertEquals(1, restored.cdDeck.size)
        assertEquals("PL123", restored.cdDeck.first().id)
        assertEquals(1, restored.history.size)
        assertEquals("Take On Me", restored.history.first().title)
    }
}
