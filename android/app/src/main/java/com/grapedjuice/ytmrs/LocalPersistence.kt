package com.grapedjuice.ytmrs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_android_bindings.CardItem
import uniffi.ytm_android_bindings.CardKind
import uniffi.ytm_android_bindings.TrackItem
import java.io.File

internal data class SavedPlaybackSnapshot(
    val track: TrackItem,
    val positionMs: Long,
)

/**
 * Lightweight local caches for instant Library/CD-deck startup, opt-in last-track resume,
 * and scrubbed in-app diagnostics export.
 */
internal object LocalPersistence {
    private const val PLAYLISTS_CACHE_FILE = "library_playlists_cache.json"
    private const val ALBUMS_CACHE_FILE = "library_albums_cache.json"
    private const val ARTISTS_CACHE_FILE = "library_artists_cache.json"
    private const val LAST_TRACK_FILE = "last_playback_state.json"

    private fun loadCards(context: Context, fileName: String): List<CardItem> {
        val file = File(context.applicationContext.filesDir, fileName)
        if (!file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val kind = CardKind.entries.firstOrNull { it.name == obj.optString("kind") }
                        ?: CardKind.PLAYLIST
                    add(
                        CardItem(
                            id = id,
                            kind = kind,
                            title = obj.optString("title"),
                            subtitle = obj.optString("subtitle"),
                            thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                            isRound = obj.optBoolean("isRound", false),
                            song = null,
                        )
                    )
                }
            }.distinctBy { it.id }
        }.getOrDefault(emptyList())
    }

    private fun saveCards(context: Context, fileName: String, items: List<CardItem>) {
        runCatching {
            val arr = JSONArray()
            items.filter { it.id.isNotBlank() }.distinctBy { it.id }.forEach { card ->
                arr.put(
                    JSONObject().apply {
                        put("id", card.id)
                        put("kind", card.kind.name)
                        put("title", card.title)
                        put("subtitle", card.subtitle)
                        put("thumbnailUrl", card.thumbnailUrl ?: "")
                        put("isRound", card.isRound)
                    }
                )
            }
            File(context.applicationContext.filesDir, fileName).writeText(arr.toString())
        }
    }

    fun loadCachedPlaylists(context: Context): List<CardItem> = loadCards(context, PLAYLISTS_CACHE_FILE)
    fun saveCachedPlaylists(context: Context, items: List<CardItem>) = saveCards(context, PLAYLISTS_CACHE_FILE, items)

    fun loadCachedAlbums(context: Context): List<CardItem> = loadCards(context, ALBUMS_CACHE_FILE)
    fun saveCachedAlbums(context: Context, items: List<CardItem>) = saveCards(context, ALBUMS_CACHE_FILE, items)

    fun loadCachedArtists(context: Context): List<CardItem> = loadCards(context, ARTISTS_CACHE_FILE)
    fun saveCachedArtists(context: Context, items: List<CardItem>) = saveCards(context, ARTISTS_CACHE_FILE, items)

    fun clearCachedPlaylists(context: Context) {
        clearAllLibraryCaches(context)
    }

    fun clearAllLibraryCaches(context: Context) {
        runCatching {
            val dir = context.applicationContext.filesDir
            File(dir, PLAYLISTS_CACHE_FILE).delete()
            File(dir, ALBUMS_CACHE_FILE).delete()
            File(dir, ARTISTS_CACHE_FILE).delete()
        }
    }

    fun saveLastTrack(context: Context, track: TrackItem, positionMs: Long) {
        runCatching {
            val obj = JSONObject().apply {
                put("id", track.id)
                put("title", track.title)
                put("artists", track.artists)
                put("artistId", track.artistId ?: "")
                put("album", track.album ?: "")
                put("albumId", track.albumId ?: "")
                if (track.durationSecs != null) put("durationSecs", track.durationSecs!!.toInt())
                put("thumbnailUrl", track.thumbnailUrl ?: "")
                put("isExplicit", track.isExplicit)
                put("isVideo", track.isVideo)
                put("positionMs", positionMs.coerceAtLeast(0L))
            }
            File(context.applicationContext.filesDir, LAST_TRACK_FILE).writeText(obj.toString())
        }
    }

    fun loadLastTrack(context: Context): SavedPlaybackSnapshot? {
        val file = File(context.applicationContext.filesDir, LAST_TRACK_FILE)
        if (!file.isFile) return null
        return runCatching {
            val obj = JSONObject(file.readText())
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@runCatching null
            val track = TrackItem(
                id = id,
                title = obj.optString("title"),
                artists = obj.optString("artists"),
                artistId = obj.optString("artistId").takeIf { it.isNotBlank() },
                album = obj.optString("album").takeIf { it.isNotBlank() },
                albumId = obj.optString("albumId").takeIf { it.isNotBlank() },
                durationSecs = if (obj.has("durationSecs") && !obj.isNull("durationSecs")) {
                    obj.optInt("durationSecs").takeIf { it >= 0 }?.toUInt()
                } else null,
                plays = null,
                thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                isExplicit = obj.optBoolean("isExplicit", false),
                isVideo = obj.optBoolean("isVideo", false),
            )
            SavedPlaybackSnapshot(track = track, positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L))
        }.getOrNull()
    }

    fun clearLastTrack(context: Context) {
        runCatching {
            File(context.applicationContext.filesDir, LAST_TRACK_FILE).delete()
        }
    }

    /**
     * Collects recent `ytm-rs` log lines for troubleshooting while stripping any auth headers,
     * cookies, SAPISID values, or signed query strings.
     */
    fun copyScrubbedDiagnostics(context: Context) {
        val app = context.applicationContext
        val version = AppUpdater.installedVersionName(app)
        val rawLogs = runCatching {
            val proc = ProcessBuilder("logcat", "-d", "-t", "200", "-s", "ytm-rs:V")
                .redirectErrorStream(true)
                .start()
            val text = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor()
            text
        }.getOrDefault("(logcat unavailable)")

        val scrubbed = scrubSecrets(rawLogs).lines().takeLast(120).joinToString("\n")
        val report = buildString {
            appendLine("ytm-rs Android Diagnostics")
            appendLine("Version: $version")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("ABI: ${android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
            appendLine("---")
            appendLine(scrubbed.ifBlank { "(no recent ytm-rs logs)" })
        }

        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("ytm-rs diagnostics", report))
        Toast.makeText(app, "Copied scrubbed debug log", Toast.LENGTH_SHORT).show()
    }

    private fun scrubSecrets(input: String): String {
        return input
            .replace(Regex("(?i)(sapisid|__secure-[a-z0-9-]+|cookie|authorization|set-cookie)\\s*[:=]\\s*[^\\s;]+"), "$1=<redacted>")
            .replace(Regex("https?://[^\\s\"']*googlevideo\\.com[^\\s\"']*"), "https://googlevideo.com/<redacted>")
    }
}
