package com.grapedjuice.ytmrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsRomanizerTest {
    @Test
    fun romanizesHangulLyrics() {
        val out = LyricsTranslator.romanizeIfJaOrKo("사랑해요")
        assertNotNull(out)
        assertEquals("saranghaeyo", out?.lowercase()?.replace(" ", "")?.replace("-", ""))
    }

    @Test
    fun romanizesJapaneseHiraganaAndKatakana() {
        val hira = LyricsTranslator.romanizeIfJaOrKo("さくら")
        assertEquals("sakura", hira?.lowercase())

        val kata = LyricsTranslator.romanizeIfJaOrKo("ミュージック")
        assertNotNull(kata)
    }

    @Test
    fun returnsNullForPlainEnglishLine() {
        assertNull(LyricsTranslator.romanizeIfJaOrKo("Never gonna give you up"))
    }
}
