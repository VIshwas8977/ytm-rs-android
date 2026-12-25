package com.grapedjuice.ytmrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YtmLinkParserTest {
    @Test
    fun parsesMusicYoutubeSongUrl() {
        val target = YtmLinkParser.parseUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=abc123")
        assertEquals(DeepLinkTarget.Song("dQw4w9WgXcQ"), target)
    }

    @Test
    fun parsesYoutuBeShortUrl() {
        val target = YtmLinkParser.parseUrl("https://youtu.be/dQw4w9WgXcQ?feature=shared")
        assertEquals(DeepLinkTarget.Song("dQw4w9WgXcQ"), target)
    }

    @Test
    fun parsesMusicYoutubePlaylistUrl() {
        val target = YtmLinkParser.parseUrl("https://music.youtube.com/playlist?list=PL1234567890")
        assertEquals(DeepLinkTarget.Playlist("PL1234567890"), target)
    }

    @Test
    fun parsesOlakAlbumPlaylistUrl() {
        val target = YtmLinkParser.parseUrl("https://music.youtube.com/playlist?list=OLAK5uy_k12345")
        assertEquals(DeepLinkTarget.Album("OLAK5uy_k12345", isBrowseId = false), target)
    }

    @Test
    fun parsesAlbumBrowseUrl() {
        val target = YtmLinkParser.parseUrl("https://music.youtube.com/browse/MPREb_abcDEF123")
        assertEquals(DeepLinkTarget.Album("MPREb_abcDEF123", isBrowseId = true), target)
    }

    @Test
    fun parsesChannelUrl() {
        val target = YtmLinkParser.parseUrl("https://music.youtube.com/channel/UC1234567890")
        assertEquals(DeepLinkTarget.Artist("UC1234567890"), target)
    }

    @Test
    fun parsesJamDeepLink() {
        val target = YtmLinkParser.parseUrl("ytmrs://jam?c=26VAUK")
        assertEquals(DeepLinkTarget.Jam("26VAUK"), target)
    }

    @Test
    fun extractsFirstUrlFromSharedText() {
        val shared = "Listen to this track: https://music.youtube.com/watch?v=abc123XYZ&si=test"
        val url = YtmLinkParser.extractFirstUrl(shared)
        val target = YtmLinkParser.parseUrl(url)
        assertEquals(DeepLinkTarget.Song("abc123XYZ"), target)
    }

    @Test
    fun parsesShortcutDeepLinks() {
        assertEquals(
            DeepLinkTarget.ShortcutLibrary(LibrarySubTab.LIKED),
            YtmLinkParser.parseUrl("ytmrs://shortcut/liked"),
        )
        assertEquals(
            DeepLinkTarget.ShortcutLibrary(LibrarySubTab.DOWNLOADS),
            YtmLinkParser.parseUrl("ytmrs://shortcut/downloads"),
        )
    }

    @Test
    fun returnsNullForUnsupportedUrl() {
        assertNull(YtmLinkParser.parseUrl("https://example.com/music"))
        assertNull(YtmLinkParser.parseUrl("not a url"))
    }
}
