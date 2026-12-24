package com.grapedjuice.ytmrs

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_android_bindings.SearchFilterValue
import uniffi.ytm_android_bindings.YtmBridge
import java.util.concurrent.atomic.AtomicInteger

data class ImportedTrackCandidate(
    val title: String,
    val artist: String,
    val selected: Boolean = true,
)

data class ImportedPlaylistPreview(
    val sourceName: String,
    val playlistTitle: String,
    val tracks: List<ImportedTrackCandidate>,
)

data class PlaylistImportResult(
    val playlistId: String,
    val playlistTitle: String,
    val totalRequested: Int,
    val matchedCount: Int,
    val unmatchedTracks: List<ImportedTrackCandidate>,
)

internal object PlaylistImporterEngine {
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    suspend fun parseFromUrl(rawUrl: String, bridge: YtmBridge): ImportedPlaylistPreview =
        withContext(Dispatchers.IO) {
            val url = rawUrl.trim()
            require(url.isNotBlank()) { "Paste a playlist URL first" }

            // 1. Spotify URL or URI
            val spotifyMatch = Regex(
                """(?:open\.spotify\.com/(?:intl-[a-z-]+/)?(playlist|album)/|spotify:(playlist|album):)([A-Za-z0-9]+)""",
                RegexOption.IGNORE_CASE,
            ).find(url)
            if (spotifyMatch != null) {
                val kind = (spotifyMatch.groupValues[1].ifBlank { spotifyMatch.groupValues[2] }).lowercase()
                val id = spotifyMatch.groupValues[3]
                return@withContext fetchSpotifyEmbed(kind, id)
            }

            // 2. YouTube / YouTube Music playlist URL
            val ytListMatch = Regex("""[?&]list=([A-Za-z0-9_-]+)""").find(url)
            if (ytListMatch != null && (url.contains("youtube.com", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true))) {
                val listId = ytListMatch.groupValues[1]
                val detail = bridge.playlist(listId, null)
                val candidates = detail.tracks.mapNotNull { t ->
                    val title = t.track.title.trim()
                    if (title.isBlank()) null
                    else ImportedTrackCandidate(title = title, artist = t.track.artists.trim())
                }
                require(candidates.isNotEmpty()) { "No tracks found in that YouTube playlist" }
                return@withContext ImportedPlaylistPreview(
                    sourceName = "YouTube Music",
                    playlistTitle = detail.title.ifBlank { "Imported YouTube Playlist" },
                    tracks = candidates,
                )
            }

            // 3. Apple Music URL
            if (url.contains("music.apple.com", ignoreCase = true)) {
                return@withContext fetchAppleMusic(url)
            }

            throw IllegalArgumentException(
                "Unsupported link. Use a public Spotify, Apple Music, or YouTube Music playlist URL, or switch to Text / CSV."
            )
        }

    private fun fetchSpotifyEmbed(kind: String, id: String): ImportedPlaylistPreview {
        val embedUrl = "https://open.spotify.com/embed/$kind/$id"
        val html = httpGetText(embedUrl)
        val nextDataMatch = Regex(
            """<script\s+id="__NEXT_DATA__"\s+type="application/json">(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        ).find(html)
            ?: throw IllegalStateException("Could not read Spotify playlist data (is the playlist public?)")

        val root = JSONObject(nextDataMatch.groupValues[1])
        val entity = root.optJSONObject("props")
            ?.optJSONObject("pageProps")
            ?.optJSONObject("state")
            ?.optJSONObject("data")
            ?.optJSONObject("entity")
            ?: throw IllegalStateException("Spotify playlist metadata was empty or private")

        val title = entity.optString("name").ifBlank {
            entity.optString("title").ifBlank { "Imported Spotify Playlist" }
        }
        val trackList = entity.optJSONArray("trackList") ?: JSONArray()
        val tracks = buildList(trackList.length()) {
            for (i in 0 until trackList.length()) {
                val item = trackList.optJSONObject(i) ?: continue
                val tTitle = item.optString("title").trim()
                val tArtist = item.optString("subtitle").replace("\u00A0", " ").trim()
                if (tTitle.isNotBlank()) {
                    add(ImportedTrackCandidate(title = tTitle, artist = tArtist))
                }
            }
        }
        require(tracks.isNotEmpty()) { "No tracks found in Spotify playlist (make sure it is public)" }
        return ImportedPlaylistPreview(
            sourceName = "Spotify",
            playlistTitle = title,
            tracks = tracks,
        )
    }

    private fun fetchAppleMusic(url: String): ImportedPlaylistPreview {
        val html = httpGetText(url)
        val ogTitle = Regex(
            """<meta\s+property="og:title"\s+content="([^"]+)"""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)?.let(::decodeHtmlEntities)?.trim()

        val tracks = mutableListOf<ImportedTrackCandidate>()
        val seen = HashSet<String>()

        // Try serialized-server-data JSON embedded by Apple Music web app
        val serializedMatch = Regex(
            """<script[^>]*id="serialized-server-data"[^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        ).find(html)
        if (serializedMatch != null) {
            runCatching {
                val raw = serializedMatch.groupValues[1].trim()
                val parsed: Any = if (raw.startsWith("[")) JSONArray(raw) else JSONObject(raw)
                extractAppleTracksFromJson(parsed, tracks, seen)
            }
        }

        // Fallback: JSON-LD MusicRecording entries
        if (tracks.isEmpty()) {
            val ldMatches = Regex(
                """<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
            ).findAll(html)
            for (m in ldMatches) {
                runCatching {
                    val obj = JSONObject(m.groupValues[1].trim())
                    val arr = obj.optJSONArray("track") ?: obj.optJSONArray("tracks") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val t = arr.optJSONObject(i) ?: continue
                        val name = t.optString("name").trim()
                        val byArtist = t.optJSONObject("byArtist")?.optString("name")?.trim().orEmpty()
                        if (name.isNotBlank() && seen.add("$name|$byArtist")) {
                            tracks.add(ImportedTrackCandidate(title = name, artist = byArtist))
                        }
                    }
                }
            }
        }

        require(tracks.isNotEmpty()) {
            "Could not extract tracks from that Apple Music link. Try exporting as CSV/text and pasting it in the Text / CSV tab."
        }
        val cleanTitle = ogTitle
            ?.replace(Regex("""\s+on Apple Music$""", RegexOption.IGNORE_CASE), "")
            ?.ifBlank { null }
            ?: "Imported Apple Music Playlist"
        return ImportedPlaylistPreview(
            sourceName = "Apple Music",
            playlistTitle = cleanTitle,
            tracks = tracks,
        )
    }

    private fun extractAppleTracksFromJson(
        node: Any?,
        out: MutableList<ImportedTrackCandidate>,
        seen: MutableSet<String>,
    ) {
        when (node) {
            is JSONObject -> {
                val contentType = node.optString("contentType")
                val trackTitle = node.optString("title").trim()
                val artistName = node.optString("artistName").trim().ifBlank {
                    node.optJSONArray("subtitleLinks")?.optJSONObject(0)?.optString("title")?.trim().orEmpty()
                }
                if ((contentType == "song" || contentType == "musicVideo" || node.has("playAction")) &&
                    trackTitle.isNotBlank() &&
                    artistName.isNotBlank()
                ) {
                    val key = "${trackTitle.lowercase()}|${artistName.lowercase()}"
                    if (seen.add(key)) {
                        out.add(ImportedTrackCandidate(title = trackTitle, artist = artistName))
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    extractAppleTracksFromJson(node.opt(k), out, seen)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractAppleTracksFromJson(node.opt(i), out, seen)
                }
            }
        }
    }

    fun parseFromTextOrCsv(rawText: String, playlistTitle: String): ImportedPlaylistPreview {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
        require(lines.isNotEmpty()) { "Paste at least one song or select a CSV/TXT file" }

        val firstCols = parseCsvRow(lines.first())
        val isCsv = lines.first().contains(",") && firstCols.size >= 2
        val tracks = mutableListOf<ImportedTrackCandidate>()

        if (isCsv) {
            val lowerCols = firstCols.map { it.lowercase().trim() }
            val titleIdx = lowerCols.indexOfFirst {
                it in listOf("track name", "title", "song", "song name", "name", "track")
            }
            val artistIdx = lowerCols.indexOfFirst {
                it in listOf("artist name(s)", "artist name", "artist", "artists", "artist(s)")
            }
            val hasHeader = titleIdx >= 0
            val startRow = if (hasHeader) 1 else 0
            val tCol = if (titleIdx >= 0) titleIdx else 0
            val aCol = if (artistIdx >= 0) artistIdx else 1

            for (i in startRow until lines.size) {
                val cols = parseCsvRow(lines[i])
                val title = cols.getOrNull(tCol)?.trim().orEmpty()
                val artist = cols.getOrNull(aCol)?.trim().orEmpty()
                if (title.isNotBlank()) {
                    tracks.add(ImportedTrackCandidate(title = title, artist = artist))
                }
            }
        } else {
            for (line in lines) {
                val cleaned = line.replace(Regex("""^\d+[.)]\s*"""), "").trim()
                val sepIdx = cleaned.indexOf(" - ").takeIf { it > 0 }
                    ?: cleaned.indexOf(" — ").takeIf { it > 0 }
                    ?: cleaned.indexOf(" – ").takeIf { it > 0 }
                if (sepIdx != null) {
                    val left = cleaned.substring(0, sepIdx).trim()
                    val right = cleaned.substring(sepIdx + 3).trim()
                    if (left.isNotBlank()) {
                        tracks.add(ImportedTrackCandidate(title = left, artist = right))
                    }
                } else if (cleaned.isNotBlank()) {
                    tracks.add(ImportedTrackCandidate(title = cleaned, artist = ""))
                }
            }
        }

        require(tracks.isNotEmpty()) { "No valid tracks found in the pasted text" }
        return ImportedPlaylistPreview(
            sourceName = if (isCsv) "CSV Import" else "Text List",
            playlistTitle = playlistTitle.ifBlank { "Imported Playlist" },
            tracks = tracks,
        )
    }

    suspend fun importToYouTubeMusic(
        bridge: YtmBridge,
        playlistTitle: String,
        tracks: List<ImportedTrackCandidate>,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): PlaylistImportResult = withContext(Dispatchers.IO) {
        val selected = tracks.filter { it.selected && it.title.isNotBlank() }
        require(selected.isNotEmpty()) { "Select at least one track to import" }

        val semaphore = Semaphore(4)
        val completed = AtomicInteger(0)
        val total = selected.size
        onProgress(0, total)

        val matched = coroutineScope {
            selected.map { candidate ->
                async {
                    semaphore.withPermit {
                        val query = if (candidate.artist.isNotBlank()) {
                            "${candidate.title} ${candidate.artist}"
                        } else {
                            candidate.title
                        }
                        val firstTry = runCatching {
                            bridge.searchFiltered(query, SearchFilterValue.SONGS).tracks.firstOrNull()?.id
                        }.getOrNull()
                        val videoId = firstTry ?: if (candidate.artist.isNotBlank()) {
                            runCatching {
                                bridge.searchFiltered(candidate.title, SearchFilterValue.SONGS).tracks.firstOrNull()?.id
                            }.getOrNull()
                        } else {
                            null
                        }
                        val done = completed.incrementAndGet()
                        onProgress(done, total)
                        candidate to videoId
                    }
                }
            }.awaitAll()
        }

        val matchedIds = matched.mapNotNull { it.second }.distinct()
        val unmatched = matched.filter { it.second == null }.map { it.first }
        require(matchedIds.isNotEmpty()) { "Could not match any tracks on YouTube Music" }

        val finalTitle = playlistTitle.trim().ifBlank { "Imported Playlist" }
        val playlistId = bridge.createPlaylist(finalTitle, matchedIds.first())
        val remaining = matchedIds.drop(1)
        if (remaining.isNotEmpty()) {
            for (chunk in remaining.chunked(50)) {
                bridge.addPlaylistTracks(playlistId, chunk, true)
            }
        }

        PlaylistImportResult(
            playlistId = playlistId,
            playlistTitle = finalTitle,
            totalRequested = total,
            matchedCount = matchedIds.size,
            unmatchedTracks = unmatched,
        )
    }

    private fun httpGetText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        YtmApplication.sharedHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} while fetching playlist")
            }
            return resp.body?.string() ?: throw IllegalStateException("Empty response from $url")
        }
    }

    private fun parseCsvRow(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    out.add(sb.toString())
                    sb.clear()
                }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }

    private fun decodeHtmlEntities(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistImporterSheet(
    isSignedIn: Boolean,
    onSignInClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var modeTab by remember { mutableIntStateOf(0) } // 0 = Link, 1 = Text / CSV
    var urlInput by remember { mutableStateOf("") }
    var textInput by remember { mutableStateOf("") }
    var customTitle by remember { mutableStateOf("Imported Playlist") }
    var isFetching by remember { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImportedPlaylistPreview?>(null) }
    var result by remember { mutableStateOf<PlaylistImportResult?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.onSuccess { contents ->
                if (!contents.isNullOrBlank()) {
                    textInput = contents
                    errorMsg = null
                }
            }.onFailure { e ->
                errorMsg = e.message ?: "Failed to read file"
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isImporting) onDismiss() },
        containerColor = Color(0xFF121417),
        contentColor = YtmPalette.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Import Playlist",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Transfer from Spotify, Apple Music, YouTube, or CSV/text",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                    )
                }
                IconButton(onClick = { if (!isImporting) onDismiss() }) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            if (!isSignedIn) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF2B1D14))
                        .border(1.dp, Color(0xFF664229), RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Sign in to YouTube Music to save imported playlists.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFD8B8),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onSignInClick) {
                        Text("Sign in", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (result != null) {
                val res = result!!
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0E2B22))
                        .border(1.dp, Color(0xFF1F5B48), RoundedCornerShape(12.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF69F0AE))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Imported \"${res.playlistTitle}\"",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFDCFFE9),
                        )
                    }
                    Text(
                        text = "Matched ${res.matchedCount} of ${res.totalRequested} tracks to your YouTube Music library.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFA7DFC6),
                    )
                    if (res.unmatchedTracks.isNotEmpty()) {
                        Text(
                            text = "Unmatched (${res.unmatchedTracks.size}): ${res.unmatchedTracks.take(5).joinToString { it.title }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFD8B8),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            result = null
                            preview = null
                            urlInput = ""
                            textInput = ""
                        }) {
                            Text("Import Another")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Done", color = Color.White)
                        }
                    }
                }
            } else if (preview == null) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = modeTab == 0,
                        onClick = { modeTab = 0; errorMsg = null },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                        icon = { Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    ) {
                        Text("Playlist Link")
                    }
                    SegmentedButton(
                        selected = modeTab == 1,
                        onClick = { modeTab = 1; errorMsg = null },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                        icon = { Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    ) {
                        Text("Text / CSV")
                    }
                }

                if (modeTab == 0) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it; errorMsg = null },
                        label = { Text("Spotify, Apple Music, or YouTube URL") },
                        placeholder = { Text("https://open.spotify.com/playlist/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = customTitle,
                        onValueChange = { customTitle = it },
                        label = { Text("New playlist name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = textInput,
                        onValueChange = { textInput = it; errorMsg = null },
                        label = { Text("Paste songs (Song - Artist) or CSV") },
                        placeholder = { Text("Blinding Lights - The Weeknd\nStarboy - The Weeknd") },
                        minLines = 4,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { filePicker.launch(arrayOf("text/*", "text/csv", "application/csv")) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Pick .csv or .txt file")
                    }
                }

                errorMsg?.let { err ->
                    Text(text = err, style = MaterialTheme.typography.bodySmall, color = YtmPalette.CoralAccent)
                }

                Button(
                    onClick = {
                        errorMsg = null
                        isFetching = true
                        scope.launch {
                            runCatching {
                                if (modeTab == 0) {
                                    PlaylistImporterEngine.parseFromUrl(urlInput, AppBridge.get(context))
                                } else {
                                    PlaylistImporterEngine.parseFromTextOrCsv(textInput, customTitle)
                                }
                            }.onSuccess { parsed ->
                                preview = parsed
                                customTitle = parsed.playlistTitle
                            }.onFailure { e ->
                                errorMsg = e.message ?: "Failed to parse playlist"
                            }
                            isFetching = false
                        }
                    },
                    enabled = !isFetching && (if (modeTab == 0) urlInput.isNotBlank() else textInput.isNotBlank()),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isFetching) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("Fetching tracks...")
                    } else {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Fetch Tracks")
                    }
                }
            } else {
                val p = preview!!
                val selectedCount = p.tracks.count { it.selected }
                OutlinedTextField(
                    value = customTitle,
                    onValueChange = { customTitle = it },
                    label = { Text("YouTube Music playlist title (${p.sourceName})") },
                    singleLine = true,
                    enabled = !isImporting,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "$selectedCount of ${p.tracks.size} tracks selected",
                    style = MaterialTheme.typography.labelMedium,
                    color = YtmPalette.TextSecondary,
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(p.tracks) { idx, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !isImporting) {
                                    val updated = p.tracks.toMutableList()
                                    updated[idx] = item.copy(selected = !item.selected)
                                    preview = p.copy(tracks = updated)
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = item.selected,
                                enabled = !isImporting,
                                onCheckedChange = { checked ->
                                    val updated = p.tracks.toMutableList()
                                    updated[idx] = item.copy(selected = checked)
                                    preview = p.copy(tracks = updated)
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.artist.isNotBlank()) {
                                    Text(
                                        text = item.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = YtmPalette.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                if (isImporting && progressTotal > 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { (progressDone.toFloat() / progressTotal).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "Matching songs on YouTube Music ($progressDone / $progressTotal)...",
                            style = MaterialTheme.typography.bodySmall,
                            color = YtmPalette.TextSecondary,
                        )
                    }
                }

                errorMsg?.let { err ->
                    Text(text = err, style = MaterialTheme.typography.bodySmall, color = YtmPalette.CoralAccent)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { preview = null; errorMsg = null },
                        enabled = !isImporting,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Back")
                    }
                    Button(
                        onClick = {
                            errorMsg = null
                            isImporting = true
                            progressDone = 0
                            progressTotal = selectedCount
                            scope.launch {
                                runCatching {
                                    PlaylistImporterEngine.importToYouTubeMusic(
                                        bridge = AppBridge.get(context),
                                        playlistTitle = customTitle,
                                        tracks = p.tracks,
                                        onProgress = { d, t ->
                                            progressDone = d
                                            progressTotal = t
                                        },
                                    )
                                }.onSuccess { res ->
                                    result = res
                                }.onFailure { e ->
                                    errorMsg = e.message ?: "Import failed"
                                }
                                isImporting = false
                            }
                        },
                        enabled = isSignedIn && !isImporting && selectedCount > 0,
                        modifier = Modifier.weight(2f),
                    ) {
                        Icon(Icons.Default.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isImporting) "Importing..." else "Import ($selectedCount)")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
