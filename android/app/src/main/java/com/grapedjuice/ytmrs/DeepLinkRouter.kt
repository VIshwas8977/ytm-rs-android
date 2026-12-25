package com.grapedjuice.ytmrs

import android.content.Context
import android.content.Intent

sealed interface DeepLinkTarget {
    data class Jam(val code: String) : DeepLinkTarget
    data class Song(val videoId: String) : DeepLinkTarget
    data class Album(val browseOrPlaylistId: String, val isBrowseId: Boolean) : DeepLinkTarget
    data class Playlist(val playlistId: String) : DeepLinkTarget
    data class Artist(val channelId: String) : DeepLinkTarget
    data class Search(val query: String, val autoplay: Boolean) : DeepLinkTarget
    data class ShortcutLibrary(val subTab: LibrarySubTab) : DeepLinkTarget
}

/**
 * Pure-Kotlin parser for YouTube Music / YouTube / Jam URLs and shared text payloads.
 */
object YtmLinkParser {
    private val URL_REGEX = Regex("""https?://[^\s<>"]+|ytmrs://[^\s<>"]+""", RegexOption.IGNORE_CASE)

    fun extractFirstUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return URL_REGEX.find(text.trim())?.value?.trimEnd('.', ',', ')', ']', ';')
    }

    fun parseUrl(rawUrl: String?): DeepLinkTarget? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val schemeSplit = trimmed.indexOf("://")
        if (schemeSplit <= 0) return null
        val scheme = trimmed.substring(0, schemeSplit).lowercase()
        val afterScheme = trimmed.substring(schemeSplit + 3)

        val queryIdx = afterScheme.indexOf('?')
        val fragIdx = afterScheme.indexOf('#')
        val pathEnd = listOf(queryIdx, fragIdx).filter { it >= 0 }.minOrNull() ?: afterScheme.length
        val hostAndPath = afterScheme.substring(0, pathEnd)
        val slashIdx = hostAndPath.indexOf('/')
        val host = (if (slashIdx >= 0) hostAndPath.substring(0, slashIdx) else hostAndPath).lowercase()
        val path = if (slashIdx >= 0) hostAndPath.substring(slashIdx) else ""
        val queryString = if (queryIdx >= 0) {
            val end = if (fragIdx > queryIdx) fragIdx else afterScheme.length
            afterScheme.substring(queryIdx + 1, end)
        } else ""
        val params = parseQueryParams(queryString)

        // 1. Jam & shortcut links
        if (scheme == "ytmrs" && host == "shortcut") {
            return when (path.trimStart('/').lowercase()) {
                "liked" -> DeepLinkTarget.ShortcutLibrary(LibrarySubTab.LIKED)
                "downloads" -> DeepLinkTarget.ShortcutLibrary(LibrarySubTab.DOWNLOADS)
                else -> null
            }
        }
        if (scheme == "ytmrs" && host == "jam") {
            val code = (params["c"] ?: params["code"])?.let { JamProtocol.normalizeCode(it) }
            if (code != null) return DeepLinkTarget.Jam(code)
        }
        if ((host == "aerimusic.app" || host == "grapedjuice.github.io") && path.contains("/jam")) {
            val code = (params["c"] ?: params["code"])?.let { JamProtocol.normalizeCode(it) }
            if (code != null) return DeepLinkTarget.Jam(code)
        }

        // 2. youtu.be/<videoId>
        if (host == "youtu.be" || host == "www.youtu.be") {
            val vid = path.trimStart('/').substringBefore('/').takeIf { it.isNotBlank() }
            if (vid != null) return DeepLinkTarget.Song(vid)
        }

        // 3. YouTube / YouTube Music URLs
        val isYtHost = host == "music.youtube.com" ||
            host == "youtube.com" ||
            host == "www.youtube.com" ||
            host == "m.youtube.com"
        if (!isYtHost) return null

        val vParam = params["v"]?.takeIf { it.isNotBlank() }
        if (vParam != null) {
            return DeepLinkTarget.Song(vParam)
        }

        val listParam = params["list"]?.takeIf { it.isNotBlank() }
        if (listParam != null) {
            return if (listParam.startsWith("OLAK5uy_")) {
                DeepLinkTarget.Album(listParam, isBrowseId = false)
            } else {
                DeepLinkTarget.Playlist(listParam)
            }
        }

        if (path.startsWith("/browse/")) {
            val id = path.removePrefix("/browse/").substringBefore('/').takeIf { it.isNotBlank() }
                ?: return null
            return when {
                id.startsWith("MPREb_") -> DeepLinkTarget.Album(id, isBrowseId = true)
                id.startsWith("VL") -> DeepLinkTarget.Playlist(id.removePrefix("VL"))
                id.startsWith("UC") -> DeepLinkTarget.Artist(id)
                else -> DeepLinkTarget.Playlist(id)
            }
        }

        if (path.startsWith("/channel/")) {
            val channelId = path.removePrefix("/channel/").substringBefore('/').takeIf { it.isNotBlank() }
            if (channelId != null) return DeepLinkTarget.Artist(channelId)
        }

        return null
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = decodeComponent(pair.substring(0, eq))
                val v = decodeComponent(pair.substring(eq + 1))
                out[k] = v
            }
        }
        return out
    }

    private fun decodeComponent(s: String): String {
        return runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    }
}

internal object DeepLinkRouter {
    fun parseIntent(intent: Intent?): DeepLinkTarget? {
        if (intent == null) return null
        val queryExtra = intent.getStringExtra("query")?.trim()?.takeIf { it.isNotEmpty() }
        if (queryExtra != null) {
            return DeepLinkTarget.Search(
                query = queryExtra,
                autoplay = intent.getBooleanExtra("autoplay", false),
            )
        }

        val dataUri = intent.data?.toString()
        YtmLinkParser.parseUrl(dataUri)?.let { return it }

        if (intent.action == Intent.ACTION_SEND) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            val extractedUrl = YtmLinkParser.extractFirstUrl(sharedText)
            YtmLinkParser.parseUrl(extractedUrl)?.let { return it }
        }
        return null
    }

    fun dispatch(target: DeepLinkTarget, viewModel: MainViewModel) {
        when (target) {
            is DeepLinkTarget.Jam -> viewModel.joinJam(target.code)
            is DeepLinkTarget.Song -> viewModel.openSharedSong(target.videoId)
            is DeepLinkTarget.Album -> {
                if (target.isBrowseId) {
                    viewModel.openAlbum(target.browseOrPlaylistId)
                } else {
                    viewModel.openPlaylist(target.browseOrPlaylistId)
                }
            }
            is DeepLinkTarget.Playlist -> viewModel.openPlaylist(target.playlistId)
            is DeepLinkTarget.Artist -> viewModel.openArtist(target.channelId)
            is DeepLinkTarget.Search -> {
                viewModel.selectTab(AppTab.SEARCH)
                viewModel.updateQuery(target.query)
                viewModel.search(autoplayFirst = target.autoplay)
            }
            is DeepLinkTarget.ShortcutLibrary -> {
                viewModel.selectTab(AppTab.LIBRARY)
                viewModel.selectLibrarySubTab(target.subTab)
            }
        }
    }
}

internal fun sharePlainText(context: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, "$subject\n$text")
    }
    context.startActivity(Intent.createChooser(send, "Share"))
}
